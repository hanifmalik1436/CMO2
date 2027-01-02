package com.cmo2.integrations.gohighlevel;

import com.cmo2.integrations.core.Health;
import com.cmo2.integrations.core.Platform;
import com.cmo2.integrations.domain.PlatformConnection;
import com.cmo2.integrations.dto.IntegrationDtos.ConnectRequest;
import com.cmo2.integrations.dto.IntegrationDtos.ConnectionResponse;
import com.cmo2.integrations.events.CustomerEnabledEvent;
import com.cmo2.integrations.gohighlevel.GhlAgencyService.GhlLocation;
import com.cmo2.integrations.gohighlevel.GhlOAuthClient.TokenGrant;
import com.cmo2.integrations.repository.PlatformConnectionRepository;
import com.cmo2.integrations.service.ConnectionService;
import com.cmo2.shared.exceptions.ApiException;
import com.cmo2.tenancy.domain.Company;
import com.cmo2.tenancy.domain.CompanyStatus;
import com.cmo2.tenancy.domain.CustomerType;
import com.cmo2.tenancy.dto.CompanyDtos.CompanyResponse;
import com.cmo2.tenancy.dto.CompanyDtos.CreateCompanyRequest;
import com.cmo2.tenancy.repository.CompanyRepository;
import com.cmo2.tenancy.service.CompanyService;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The owner's customer list: every sub-account under the agency and which of them are enabled in
 * CMO², plus individual customers with their own GHL account. Enabling a sub-account creates its
 * customer (a company) and connects it through the agency; an individual one connects with its own key.
 */
@Service
public class GhlCustomerService {

    private static final String LOCATION_ID = "[A-Za-z0-9_-]{1,64}";
    private static final int MAX_NAME = 160;

    private final GhlAgencyService agency;
    private final CompanyService companyService;
    private final CompanyRepository companyRepo;
    private final ConnectionService connectionService;
    private final PlatformConnectionRepository connectionRepo;
    private final ApplicationEventPublisher events;

    public GhlCustomerService(GhlAgencyService agency, CompanyService companyService, CompanyRepository companyRepo,
                              ConnectionService connectionService, PlatformConnectionRepository connectionRepo,
                              ApplicationEventPublisher events) {
        this.agency = agency;
        this.companyService = companyService;
        this.companyRepo = companyRepo;
        this.connectionService = connectionService;
        this.connectionRepo = connectionRepo;
        this.events = events;
    }

    /** A customer CMO² manages, from the agency or with its own GHL account, and how its connection is doing. */
    public record Customer(Long companyId, String name, CustomerType customerType, String locationId, String website,
                           Long connectionId, String maskedKey, String connectionStatus,
                           String health, Instant lastSyncAt, String lastError) {}

    public record AddIndividualRequest(
            @NotBlank @Size(max = MAX_NAME) String name,
            @Size(max = 255) String website,
            @NotBlank @Pattern(regexp = LOCATION_ID, message = "must be a GHL location id") String locationId,
            @NotBlank @Size(max = 4096) String apiKey) {}

    public record SubAccount(String locationId, String name, String email, String phone, String website,
                             String timezone, String city, String country,
                             boolean enabled, Long companyId, CustomerType customerType, Long connectionId,
                             String health, Instant lastSyncAt, String lastError) {}

    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public List<SubAccount> listSubAccounts() {
        List<GhlLocation> locations = agency.listLocations();
        Map<String, Company> enabled = companyRepo.findAllByOrderByCreatedAtDesc().stream()
                .filter(c -> c.getGhlLocationId() != null)
                .collect(Collectors.toMap(Company::getGhlLocationId, Function.identity(), (a, b) -> a));
        return locations.stream()
                .map(l -> toSubAccount(l, enabled.get(l.id())))
                .toList();
    }

    @Transactional
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public SubAccount enable(String locationId) {
        if (locationId == null || !locationId.matches(LOCATION_ID)) {
            throw ApiException.badRequest("Invalid GHL sub-account id");
        }
        assertNotAdded(locationId);

        TokenGrant token;
        GhlLocation location;
        try {
            token = agency.mintLocationToken(locationId);
            location = agency.getLocation(locationId, token.accessToken());
        } catch (GhlApiException e) {
            throw ApiException.badRequest("GoHighLevel would not open that sub-account. It may not belong to your agency, "
                    + "or the app is missing a scope: " + e.getMessage());
        }

        CompanyResponse company = companyService.create(new CreateCompanyRequest(
                uniqueName(location.name(), locationId), null, null, location.website()));
        companyService.linkGhlLocation(company.id(), locationId, CustomerType.AGENCY);
        connectionService.connectAgencyLocation(company.id(), locationId, token);

        Company saved = companyRepo.findByGhlLocationId(locationId)
                .orElseThrow(() -> new IllegalStateException("Customer vanished right after it was enabled"));
        // Workspace pages are set up after this commits, so a slow or failing tool never undoes the enable.
        events.publishEvent(new CustomerEnabledEvent(saved.getTenantId(), saved.getId(), saved.getName()));
        return toSubAccount(location, saved);
    }

    /** Every active customer. Reads only CMO²'s own data, so it works while GHL or the agency connection is down. */
    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public List<Customer> listCustomers() {
        return companyRepo.findAllByOrderByCreatedAtDesc().stream()
                .filter(c -> c.getStatus() == CompanyStatus.ACTIVE)
                .map(this::toCustomer)
                .toList();
    }

    /**
     * Adds a customer who has their own GHL account outside the agency, connected with a Private
     * Integration token from it. Nothing is saved unless GHL accepts the token.
     */
    @Transactional
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public Customer addIndividual(AddIndividualRequest req) {
        String locationId = req.locationId();
        assertNotAdded(locationId);
        String website = req.website() == null || req.website().isBlank() ? null : req.website().trim();
        CompanyResponse company = companyService.create(
                new CreateCompanyRequest(req.name().trim(), null, null, website));
        companyService.linkGhlLocation(company.id(), locationId, CustomerType.INDIVIDUAL);
        ConnectionResponse conn = connectionService.connect(company.id(),
                new ConnectRequest(Platform.GOHIGHLEVEL.name(), req.apiKey().trim(), locationId));
        if (Health.RED.name().equals(conn.health())) {
            throw ApiException.badRequest("Nothing was saved, because the connection test failed: " + conn.lastError()
                    + ". Check the location id, and that the token was created inside that sub-account"
                    + " with the locations.readonly scope.");
        }

        Company saved = companyRepo.findByGhlLocationId(locationId)
                .orElseThrow(() -> new IllegalStateException("Customer vanished right after it was added"));
        events.publishEvent(new CustomerEnabledEvent(saved.getTenantId(), saved.getId(), saved.getName()));
        return toCustomer(saved);
    }

    private void assertNotAdded(String locationId) {
        companyRepo.findByGhlLocationId(locationId).ifPresent(c -> {
            throw ApiException.conflict("That sub-account is already added as the customer '" + c.getName() + "'"
                    + (c.getStatus() == CompanyStatus.ARCHIVED ? " (archived)" : ""));
        });
    }

    private Customer toCustomer(Company c) {
        ConnectionResponse conn = connectionRepo.findFirstByCompanyIdAndPlatform(c.getId(), Platform.GOHIGHLEVEL)
                .map(ConnectionResponse::of).orElse(null);
        return new Customer(c.getId(), c.getName(), c.getCustomerType(), c.getGhlLocationId(), c.getWebsite(),
                conn == null ? null : conn.id(),
                conn == null ? null : conn.maskedKey(),
                conn == null ? null : conn.status(),
                conn == null ? null : conn.health(),
                conn == null ? null : conn.lastSyncAt(),
                conn == null ? null : conn.lastError());
    }

    private SubAccount toSubAccount(GhlLocation l, Company company) {
        PlatformConnection conn = company == null ? null
                : connectionRepo.findFirstByCompanyIdAndPlatform(company.getId(), Platform.GOHIGHLEVEL).orElse(null);
        return new SubAccount(l.id(), l.name(), l.email(), l.phone(), l.website(), l.timezone(), l.city(), l.country(),
                company != null,
                company == null ? null : company.getId(),
                company == null ? null : company.getCustomerType(),
                conn == null ? null : conn.getId(),
                conn == null ? null : conn.getHealth().name(),
                conn == null ? null : conn.getLastSyncAt(),
                conn == null ? null : conn.getLastError());
    }

    private String uniqueName(String ghlName, String locationId) {
        String base = ghlName == null || ghlName.isBlank() ? "GHL sub-account " + locationId : ghlName.trim();
        base = base.length() > MAX_NAME ? base.substring(0, MAX_NAME) : base;
        if (!companyRepo.existsByName(base)) {
            return base;
        }
        String suffix = " (" + locationId + ")";
        String head = base.length() + suffix.length() > MAX_NAME ? base.substring(0, MAX_NAME - suffix.length()) : base;
        return head + suffix;
    }
}
