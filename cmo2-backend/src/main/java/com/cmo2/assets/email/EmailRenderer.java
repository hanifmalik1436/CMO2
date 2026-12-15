package com.cmo2.assets.email;

import com.cmo2.assets.domain.Asset;
import com.cmo2.assets.domain.AssetType;
import com.cmo2.assets.dto.AssetDtos.EmailInfo;
import com.cmo2.assets.landing.LandingContent;
import com.cmo2.assets.landing.LandingPage;
import com.cmo2.assets.landing.LandingPage.Brand;
import com.cmo2.assets.service.ApprovalService;
import com.cmo2.customers.domain.CustomerProfile;
import com.cmo2.customers.repository.CustomerProfileRepository;
import com.cmo2.shared.exceptions.ApiException;
import com.cmo2.tenancy.domain.Company;
import com.cmo2.tenancy.repository.CompanyRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * An email or landing page asset as it is sent: its subject, its HTML (with the customer's logo),
 * and an email's eBook link as an attachment.
 */
@Component
public class EmailRenderer {

    private final CompanyRepository companies;
    private final CustomerProfileRepository profiles;
    private final ObjectMapper json;

    public EmailRenderer(CompanyRepository companies, CustomerProfileRepository profiles, ObjectMapper json) {
        this.companies = companies;
        this.profiles = profiles;
        this.json = json;
    }

    public record Rendered(String subject, String preview, String html, List<String> attachments) {}

    public EmailContent content(Asset asset) {
        return EmailContent.parse(ApprovalService.body(asset, json));
    }

    public LandingContent landing(Asset asset) {
        return LandingContent.parse(ApprovalService.body(asset, json));
    }

    public String companyName(Asset asset) {
        return companies.findById(asset.getCompanyId()).map(Company::getName).orElse(null);
    }

    /** What the customer's pages and emails say about the business. Reads by tenant, so it also works off-request. */
    public Brand brand(Asset asset) {
        Company c = companies.findById(asset.getCompanyId())
                .filter(x -> asset.getTenantId() == null || asset.getTenantId().equals(x.getTenantId())).orElse(null);
        CustomerProfile p = profiles.findByTenantIdAndCompanyId(asset.getTenantId(), asset.getCompanyId()).orElse(null);
        String name = p != null && p.getGhlBusinessName() != null ? p.getGhlBusinessName() : c == null ? null : c.getName();
        return new Brand(name, p == null ? null : p.getLogoUrl(), c == null ? null : c.getWebsite(),
                p == null ? null : p.getPhone(), p == null ? null : p.getEmail(), p == null ? null : p.getCity());
    }

    /** For the approval queue: subject, preview, file or page link, and whether it can be sent. */
    public EmailInfo info(Asset asset) {
        String logo = brand(asset).logoUrl();
        if (asset.getType() == AssetType.LANDING_PAGE) {
            LandingContent c = landing(asset);
            return new EmailInfo(c.subject(), c.preview(), c.buttonText(), null, null, asset.getGhlTemplateId(),
                    c.problem(), asset.getPageUrl(), asset.getPageSource(), logo);
        }
        EmailContent c = content(asset);
        return new EmailInfo(c.subject(), c.preview(), c.buttonText(), asset.getAttachmentUrl(), asset.getAttachmentName(),
                asset.getGhlTemplateId(), c.problem(), null, null, logo);
    }

    /** Throws 400 when the draft can't be sent (e.g. it has no subject line). */
    public Rendered render(Asset asset) {
        Brand brand = brand(asset);
        if (asset.getType() == AssetType.LANDING_PAGE) {
            LandingContent c = landing(asset);
            if (c.problem() != null) throw ApiException.badRequest(c.problem());
            return new Rendered(c.ghlSubject(), c.ghlPreview(), LandingPage.email(c, brand, asset.getPageUrl()), List.of());
        }
        EmailContent content = content(asset);
        String problem = content.problem();
        if (problem != null) throw ApiException.badRequest(problem);
        String url = asset.getAttachmentUrl();
        return new Rendered(content.ghlSubject(), content.ghlPreview(),
                content.html(brand.companyName(), brand.logoUrl(), url, asset.getAttachmentName()),
                url == null ? List.of() : List.of(url));
    }
}
