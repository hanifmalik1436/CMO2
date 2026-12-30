package com.cmo2.integrations.manychat;

import com.cmo2.integrations.manychat.ManyChatClient.ManyChatException;
import com.cmo2.integrations.manychat.ManyChatClient.PageInfo;
import com.cmo2.shared.audit.AuditService;
import com.cmo2.shared.crypto.AesGcmService;
import com.cmo2.shared.exceptions.ApiException;
import com.cmo2.shared.security.TenantContext;
import com.cmo2.shared.tenancy.TenantGuard;
import com.cmo2.tenancy.repository.CompanyRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

/**
 * Stage 1 (Innovation), publishing: a customer's own ManyChat account, connected with its API key so
 * approved SMS texts can be pushed into its bot fields. The key is checked with ManyChat before it
 * is stored, kept only encrypted, and shown as {@code ••••last4}.
 */
@Service
public class ManyChatService {

    private final ManyChatConnectionRepository connections;
    private final CompanyRepository companies;
    private final ManyChatClient client;
    private final AesGcmService crypto;
    private final AuditService audit;

    public ManyChatService(ManyChatConnectionRepository connections, CompanyRepository companies, ManyChatClient client,
                           AesGcmService crypto, AuditService audit) {
        this.connections = connections;
        this.companies = companies;
        this.client = client;
        this.crypto = crypto;
        this.audit = audit;
    }

    /** The connection as the UI sees it. */
    public record Status(boolean connected, String pageName, String keyLast4, Long lastPushAssetId, java.time.Instant lastPushAt) {}

    @Transactional(readOnly = true)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public Status status(Long companyId) {
        requireCompany(companyId);
        return find(companyId).map(ManyChatService::status).orElse(new Status(false, null, null, null, null));
    }

    @Transactional
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public Status connect(Long companyId, String apiKey) {
        requireCompany(companyId);
        String key = apiKey == null ? "" : apiKey.strip();
        if (key.isEmpty()) throw ApiException.badRequest("Paste the ManyChat API key");
        PageInfo page;
        try {
            page = client.pageInfo(key);
        } catch (ManyChatException e) {
            throw ApiException.badRequest(e.getMessage());
        }
        ManyChatConnection c = find(companyId).orElseGet(ManyChatConnection::new);
        c.setCompanyId(companyId);
        c.setApiKeyEnc(crypto.encrypt(key));
        c.setApiKeyLast4(key.length() <= 4 ? key : key.substring(key.length() - 4));
        c.setPageName(page.name());
        c = connections.save(c);
        audit.record("MANYCHAT_CONNECTED", "Company", String.valueOf(companyId),
                "ManyChat account " + (page.name() == null ? "" : "\"" + page.name() + "\" ") + "connected");
        return status(c);
    }

    @Transactional
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public void disconnect(Long companyId) {
        requireCompany(companyId);
        find(companyId).ifPresent(c -> {
            connections.delete(c);
            audit.record("MANYCHAT_DISCONNECTED", "Company", String.valueOf(companyId), "ManyChat key removed");
        });
    }

    /** What a push wrote: the bot field names in order and the account they went to. */
    public record Pushed(String pageName, java.util.List<String> fields) {}

    /**
     * Internal (the caller has checked the role and the approval): creates any missing text bot
     * fields, sets them all, and remembers which asset was pushed. 409 when ManyChat isn't
     * connected, 502 when ManyChat refuses.
     */
    @Transactional
    public Pushed pushBotFields(Long companyId, Long assetId, java.util.LinkedHashMap<String, String> values) {
        ManyChatConnection c = find(companyId).orElseThrow(() -> ApiException.conflict(
                "This customer has no ManyChat account connected: add its API key on the customer's page"));
        String key;
        try {
            key = crypto.decrypt(c.getApiKeyEnc());
        } catch (RuntimeException e) {
            throw ApiException.conflict("The stored ManyChat key can't be read: connect it again");
        }
        try {
            java.util.Set<String> existing = new java.util.HashSet<>();
            for (ManyChatClient.BotField f : client.botFields(key)) existing.add(f.name());
            for (String name : values.keySet()) {
                if (!existing.contains(name)) {
                    client.createTextBotField(key, name, "Approved SMS text, written by CMO²");
                }
            }
            client.setBotFields(key, values);
        } catch (ManyChatException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, e.getMessage());
        }
        c.setLastPushAssetId(assetId);
        c.setLastPushAt(java.time.Instant.now());
        connections.save(c);
        return new Pushed(c.getPageName(), java.util.List.copyOf(values.keySet()));
    }

    /** Internal: whether this customer has ManyChat connected (no exception). */
    public Optional<Status> statusIfConnected(Long companyId) {
        return find(companyId).map(ManyChatService::status);
    }

    private Optional<ManyChatConnection> find(Long companyId) {
        return connections.findByTenantIdAndCompanyId(TenantContext.requireTenantId(), companyId);
    }

    private void requireCompany(Long companyId) {
        TenantGuard.owned(companies.findById(companyId)).orElseThrow(() -> ApiException.notFound("Customer not found"));
    }

    private static Status status(ManyChatConnection c) {
        return new Status(true, c.getPageName(), c.getApiKeyLast4(), c.getLastPushAssetId(), c.getLastPushAt());
    }
}
