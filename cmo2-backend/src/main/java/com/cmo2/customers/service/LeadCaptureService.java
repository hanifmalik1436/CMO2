package com.cmo2.customers.service;

import com.cmo2.customers.domain.CaptureMode;
import com.cmo2.customers.domain.CustomerProfile;
import com.cmo2.customers.dto.LeadCaptureDtos.LeadCaptureForm;
import com.cmo2.customers.dto.LeadCaptureDtos.LeadCaptureRequest;
import com.cmo2.customers.dto.LeadCaptureDtos.LeadCaptureResponse;
import com.cmo2.customers.repository.CustomerProfileRepository;
import com.cmo2.integrations.gohighlevel.GhlApiException;
import com.cmo2.integrations.gohighlevel.GhlFormLinks;
import com.cmo2.integrations.gohighlevel.GhlForms;
import com.cmo2.integrations.gohighlevel.GhlMedia;
import com.cmo2.integrations.manychat.ManyChatService;
import com.cmo2.shared.audit.AuditService;
import com.cmo2.shared.exceptions.ApiException;
import com.cmo2.shared.tenancy.TenantGuard;
import com.cmo2.tenancy.domain.Company;
import com.cmo2.tenancy.repository.CompanyRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Stage 1 (Innovation): the customer's lead capture link, where an SMS campaign sends people to
 * leave their email and phone. By default a hosted form in the customer's GHL sub-account; for
 * customers with ManyChat, a ManyChat link that opens their capture flow. Either way the details
 * end up on a GHL contact. CMO² only places the link: the form and the flow are built in GHL and
 * ManyChat, from the recipes shown here.
 */
@Service
public class LeadCaptureService {

    /** Demo connections show these, so the screens work end to end. */
    static final List<LeadCaptureForm> DEMO_FORMS = List.of(
            new LeadCaptureForm("demo-form-contact", "Contact us (demo)"), new LeadCaptureForm("demo-form-free-visit", "Free first visit (demo)"));

    /** Hosts a ManyChat capture link may be on. */
    private static final List<String> MANYCHAT_HOSTS = List.of("m.me", "ig.me", "manychat.com");

    /** A resolved link: the mode it came from and the URL to put in a text. */
    public record Link(CaptureMode mode, String url) {}

    private final CustomerProfileRepository profiles;
    private final CompanyRepository companies;
    private final GhlForms forms;
    private final GhlMedia media;
    private final ManyChatService manyChat;
    private final AuditService audit;
    private final String formBase;

    public LeadCaptureService(CustomerProfileRepository profiles, CompanyRepository companies, GhlForms forms, GhlMedia media,
                              ManyChatService manyChat, AuditService audit,
                              @Value("${cmo2.ghl.form-embed-base:${CMO2_GHL_FORM_EMBED_BASE:" + GhlFormLinks.DEFAULT_BASE + "}}") String formBase) {
        this.profiles = profiles;
        this.companies = companies;
        this.forms = forms;
        this.media = media;
        this.manyChat = manyChat;
        this.audit = audit;
        this.formBase = GhlFormLinks.base(formBase);
    }

    @Transactional(readOnly = true, noRollbackFor = GhlApiException.class)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public LeadCaptureResponse options(Long companyId) {
        Company company = owned(companyId);
        CustomerProfile p = profiles.findByTenantIdAndCompanyId(company.getTenantId(), companyId).orElse(null);
        Boolean live = live(companyId);
        List<LeadCaptureForm> list = List.of();
        String problem = null;
        if (live == null) {
            problem = "This customer has no GoHighLevel connection, so its forms can't be listed";
        } else {
            try {
                list = formList(companyId, live);
            } catch (GhlApiException e) {
                problem = "GHL forms: " + e.getMessage();
            }
        }
        CaptureMode mode = p == null ? CaptureMode.NONE : p.getCaptureMode();
        String example = p == null ? null : resolve(p, "example-campaign");
        return new LeadCaptureResponse(mode.name(), p == null ? null : p.getCaptureFormId(), p == null ? null : p.getCaptureFormName(),
                p == null ? null : p.getCaptureFormUrl(), p == null ? null : p.getCaptureManychatUrl(), example,
                Boolean.TRUE.equals(live), list, problem, manyChat.statusIfConnected(companyId).isPresent(), ghlRecipe(), manyChatRecipe());
    }

    @Transactional(noRollbackFor = GhlApiException.class)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public LeadCaptureResponse save(Long companyId, LeadCaptureRequest request) {
        Company company = owned(companyId);
        CaptureMode mode = CaptureMode.valueOf(request.mode());
        String formId = blankToNull(request.formId());
        String formUrl = blankToNull(request.formUrl());
        String manyChatUrl = blankToNull(request.manyChatUrl());
        CustomerProfile p = profiles.findByTenantIdAndCompanyId(company.getTenantId(), companyId).orElseGet(() -> {
            CustomerProfile n = new CustomerProfile();
            n.setTenantId(company.getTenantId());
            n.setCompanyId(companyId);
            return n;
        });

        if (mode == CaptureMode.GHL_FORM) {
            if (formId != null && formUrl != null) throw ApiException.badRequest("Choose a form or paste a form link, not both");
            if (formId == null && formUrl == null) throw ApiException.badRequest("Choose one of the customer's GHL forms or paste a form link");
            if (formId != null) {
                if (!GhlFormLinks.FORM_ID.matcher(formId).matches()) throw ApiException.badRequest("That isn't a GHL form id");
                Boolean live = live(companyId);
                if (live == null) throw ApiException.badRequest("This customer has no GoHighLevel connection; paste the form link instead");
                List<LeadCaptureForm> list;
                try {
                    list = formList(companyId, live);
                } catch (GhlApiException e) {
                    throw ApiException.badRequest("Couldn't check the form with GoHighLevel (" + e.getMessage() + "); paste the form link instead");
                }
                LeadCaptureForm form = list.stream().filter(f -> f.id().equals(formId)).findFirst()
                        .orElseThrow(() -> ApiException.badRequest("That form isn't in the customer's GHL sub-account"));
                p.setCaptureFormId(formId);
                p.setCaptureFormName(form.name());
                p.setCaptureFormUrl(null);
            } else {
                if (!GhlFormLinks.HTTPS_URL.matcher(formUrl).matches()) throw ApiException.badRequest("The form link must be an https:// link");
                p.setCaptureFormUrl(formUrl);
                p.setCaptureFormId(null);
                p.setCaptureFormName(null);
            }
        } else if (mode == CaptureMode.MANYCHAT) {
            if (manyChatUrl == null) throw ApiException.badRequest("Paste the ManyChat link (m.me/… or ig.me/…)");
            if (!manyChatLink(manyChatUrl)) {
                throw ApiException.badRequest("That isn't a ManyChat link: use an https:// link on m.me, ig.me or manychat.com");
            }
            p.setCaptureManychatUrl(manyChatUrl);
        }
        p.setCaptureMode(mode);
        profiles.save(p);
        audit.record("LEAD_CAPTURE_CHANGED", "Company", String.valueOf(companyId), "Lead capture link: " + mode
                + (mode == CaptureMode.GHL_FORM ? " " + (p.getCaptureFormId() != null ? "form " + p.getCaptureFormId() : p.getCaptureFormUrl()) : "")
                + (mode == CaptureMode.MANYCHAT ? " " + p.getCaptureManychatUrl() : ""));
        return options(companyId);
    }

    /**
     * Internal (the caller has checked the role): the link an SMS campaign puts in its text, with
     * the campaign's tracking values on a GHL form link. Empty when the customer has none.
     */
    public Optional<Link> link(Long tenantId, Long companyId, String campaignSlug) {
        return profiles.findByTenantIdAndCompanyId(tenantId, companyId)
                .flatMap(p -> Optional.ofNullable(resolve(p, campaignSlug)).map(url -> new Link(p.getCaptureMode(), url)));
    }

    /** Internal: whether the customer has a capture link set (for generation). */
    public boolean hasLink(Long tenantId, Long companyId) {
        return link(tenantId, companyId, "x").isPresent();
    }

    /** The URL for the profile's mode, or null. ManyChat links are used as pasted: ref links don't take extra parameters well. */
    String resolve(CustomerProfile p, String campaignSlug) {
        return switch (p.getCaptureMode() == null ? CaptureMode.NONE : p.getCaptureMode()) {
            case GHL_FORM -> {
                String url = p.getCaptureFormUrl() != null ? p.getCaptureFormUrl() : GhlFormLinks.hosted(formBase, p.getCaptureFormId());
                yield url == null ? null : withTracking(url, campaignSlug);
            }
            case MANYCHAT -> p.getCaptureManychatUrl() != null && manyChatLink(p.getCaptureManychatUrl()) ? p.getCaptureManychatUrl() : null;
            case NONE -> null;
        };
    }

    /** {@code url} with {@code utm_source=sms} and the campaign, so GHL's attribution shows which campaign brought the lead. */
    static String withTracking(String url, String campaignSlug) {
        String slug = slug(campaignSlug);
        int hash = url.indexOf('#');
        String base = hash < 0 ? url : url.substring(0, hash), fragment = hash < 0 ? "" : url.substring(hash);
        return base + (base.contains("?") ? "&" : "?") + "utm_source=sms" + (slug.isEmpty() ? "" : "&utm_campaign=" + slug) + fragment;
    }

    /** "Spring check-in!" → "spring-check-in": letters and digits only, at most 40 characters. */
    public static String slug(String s) {
        if (s == null) return "";
        String plain = Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        String slug = plain.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
        return slug.length() <= 40 ? slug : slug.substring(0, 40).replaceAll("-$", "");
    }

    static boolean manyChatLink(String url) {
        if (url == null || !GhlFormLinks.HTTPS_URL.matcher(url).matches()) return false;
        try {
            String host = URI.create(url).getHost();
            if (host == null) return false;
            String h = host.toLowerCase(Locale.ROOT);
            return MANYCHAT_HOSTS.stream().anyMatch(ok -> h.equals(ok) || h.endsWith("." + ok));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    static List<String> ghlRecipe() {
        return List.of(
                "In GHL open Sites → Forms and make (or pick) a form that asks for first name, email, phone and SMS consent.",
                "Choose it here, or paste its link if the sub-account uses its own domain.",
                "Optional: a workflow \"Form submitted (this form) → Add tag cmo2-lead\" to follow up. GHL matches the contact by "
                        + "phone or email, so a texted contact is updated, not duplicated.",
                "Each campaign adds utm_source=sms and its own utm_campaign to the link, so the contact's attribution shows which "
                        + "campaign brought them.");
    }

    static List<String> manyChatRecipe() {
        return List.of(
                "In ManyChat build a flow behind a ref link (Growth Tools → Ref URL): ask for email, phone and SMS consent with "
                        + "User Input steps (Messenger and Instagram offer the person's own email and phone as a one-tap reply).",
                "In GHL create a workflow with the Inbound Webhook trigger and copy its URL. Add Create/Update Contact (map email, "
                        + "phone, first_name), then Add tag cmo2-lead.",
                "In the ManyChat flow add one External Request: POST to that URL with a JSON body of email, phone, first_name and "
                        + "consent.",
                "The Inbound Webhook is a GHL premium trigger, about $0.01 per run, charged to the agency wallet (it can be rebilled "
                        + "to the customer).",
                "Paste the ref link here. It's used as it is: ManyChat shows which link brought each subscriber.");
    }

    // ------------------------------------------------------------------ helpers

    /** True for a real sub-account, false for a demo connection, null when there's no GHL connection. */
    private Boolean live(Long companyId) {
        try {
            return media.live(companyId);
        } catch (GhlApiException e) {
            return true; // reached GHL but it refused: treat as live, the form list will say why
        } catch (ApiException e) {
            return null;
        }
    }

    private List<LeadCaptureForm> formList(Long companyId, boolean live) {
        if (!live) return DEMO_FORMS;
        return forms.forms(companyId).stream().map(f -> new LeadCaptureForm(f.id(), f.name())).toList();
    }

    private Company owned(Long companyId) {
        return TenantGuard.owned(companies.findById(companyId)).orElseThrow(() -> ApiException.notFound("Customer not found"));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
