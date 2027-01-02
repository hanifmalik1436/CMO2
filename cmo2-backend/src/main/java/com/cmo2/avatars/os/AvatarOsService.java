package com.cmo2.avatars.os;

import com.cmo2.ai.AiCallScope;
import com.cmo2.ai.AiService;
import com.cmo2.ai.PromptRegistry;
import com.cmo2.assets.domain.AssetType;
import com.cmo2.assets.dto.AssetDtos.AssetResponse;
import com.cmo2.assets.service.GenerationService;
import com.cmo2.avatars.os.AvatarOsDtos.FileText;
import com.cmo2.avatars.os.AvatarOsDtos.OfferDraft;
import com.cmo2.avatars.os.AvatarOsDtos.Message;
import com.cmo2.avatars.os.AvatarOsDtos.Overview;
import com.cmo2.avatars.os.AvatarOsDtos.StartRequest;
import com.cmo2.avatars.os.AvatarOsDtos.StepOverview;
import com.cmo2.avatars.os.AvatarOsDtos.AvatarSource;
import com.cmo2.avatars.os.AvatarOsDtos.SavedAvatar;
import com.cmo2.avatars.domain.AvatarRun;
import com.cmo2.avatars.os.AvatarOsDtos.WorkDetail;
import com.cmo2.avatars.os.AvatarOsDtos.WorkSummary;
import com.cmo2.avatars.os.AvatarOsInputs.Given;
import com.cmo2.avatars.os.AvatarOsInputs.Page;
import com.cmo2.avatars.service.AvatarRunner;
import com.cmo2.customers.service.CustomerIdentityService;
import com.cmo2.customers.service.CustomerProfileService;
import com.cmo2.customers.service.CustomerProfileService.AvatarOsProfile;
import com.cmo2.shared.audit.AuditService;
import com.cmo2.shared.exceptions.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.cmo2.shared.tenancy.TenantGuard;
import com.cmo2.studio.service.SourceIntake;
import com.cmo2.studio.service.SourceIntake.Extracted;
import com.cmo2.tenancy.domain.Company;
import com.cmo2.tenancy.repository.CompanyRepository;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Avatar OS (Strange Loop stage 1, Innovation): the steps after the customer avatar, each run saved
 * per customer and building on the ones before. Nothing here reaches customers: the lead magnet,
 * landing page and emails become drafts that wait in Approvals, and the brand story and positioning
 * reach other AI calls only when the owner chooses them. Methods aren't transactional: a run must be
 * committed before the background runner looks for it.
 */
@Service
public class AvatarOsService {

    private static final Logger log = LoggerFactory.getLogger(AvatarOsService.class);

    static final int MAX_IDENTITY_PART = 4_000;
    static final String STORY_MINER_OPENING = "Let's find the stories behind this business. To start: how did it begin? "
            + "What was going on in the founder's life when they decided to start it?";

    private final AvatarOsWorkRepository works;
    private final AvatarOsMessageRepository messages;
    private final AvatarOsRunner runner;
    private final AvatarOsInputs inputs;
    private final AvatarOsChats chats;
    private final CompanyRepository companies;
    private final CustomerProfileService profiles;
    private final CustomerIdentityService identity;
    private final SourceIntake intake;
    private final GenerationService generation;
    private final AiService ai;
    private final PromptRegistry prompts;
    private final AuditService audit;

    public AvatarOsService(AvatarOsWorkRepository works, AvatarOsMessageRepository messages, AvatarOsRunner runner,
                           AvatarOsInputs inputs, AvatarOsChats chats, CompanyRepository companies,
                           CustomerProfileService profiles, CustomerIdentityService identity, SourceIntake intake,
                           GenerationService generation, AiService ai, PromptRegistry prompts, AuditService audit) {
        this.works = works;
        this.messages = messages;
        this.runner = runner;
        this.inputs = inputs;
        this.chats = chats;
        this.companies = companies;
        this.profiles = profiles;
        this.identity = identity;
        this.intake = intake;
        this.generation = generation;
        this.ai = ai;
        this.prompts = prompts;
        this.audit = audit;
    }

    // ---- reading ---------------------------------------------------------------------------

    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST','ANALYST')")
    public Overview overview(Long companyId) {
        Company company = owned(companyId);
        AvatarOsProfile profile = profiles.avatarOsProfile(company.getTenantId(), companyId);
        List<AvatarOsWork> all = works.findByTenantIdAndCompanyIdOrderByIdDesc(company.getTenantId(), companyId);
        List<StepOverview> steps = Arrays.stream(AvatarOsStep.values())
                .map(step -> new StepOverview(step, step.label, step.reads(), step.chat,
                        all.stream().filter(w -> w.getStep() == step).map(w -> summary(w, profile)).toList(),
                        step.reads().stream().filter(r -> inputs.chosen(company.getTenantId(), companyId, r).isEmpty()).toList()))
                .toList();
        AvatarSource avatar = inputs.avatarRun(company.getTenantId(), companyId)
                .map(r -> new AvatarSource(r.getId(), r.getTitle(), r.profileText().equals(profile.avatar()),
                        !r.marketLanguage().isEmpty(), inputs.competitors(r).stream().map(c -> c.name()).toList()))
                .orElse(null);
        List<SavedAvatar> saved = inputs.savedAvatars(company.getTenantId(), companyId).stream()
                .map(r -> new SavedAvatar(r.getId(), r.getTitle(), avatarName(r), r.isPrimary(), !r.marketLanguage().isEmpty(),
                        inputs.competitors(r).stream().map(c -> c.name()).toList()))
                .toList();
        return new Overview(companyId, profile.avatar() != null && !profile.avatar().isBlank(), profile.offerDetails(),
                profile.positioning(), profile.brandStory(), steps, avatar,
                AvatarOsInputs.blank(company.getWebsite()) ? null : company.getWebsite().strip(), saved, profile.offerSkipped());
    }

    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST','ANALYST')")
    public WorkDetail get(Long workId) {
        return detail(ownedWork(workId));
    }

    // ---- running steps ---------------------------------------------------------------------

    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST')")
    public WorkDetail start(Long companyId, AvatarOsStep step, StartRequest req) {
        Company company = owned(companyId);
        if (works.existsByTenantIdAndCompanyIdAndStepAndStatus(company.getTenantId(), companyId, step, AvatarOsWork.RUNNING)) {
            throw ApiException.conflict(step.label + " is already being written for this customer; wait for it to finish");
        }
        List<String> links = req.links() == null ? List.of() : req.links().stream().map(String::strip).distinct().toList();
        boolean takesLinks = step == AvatarOsStep.POSITIONING || step == AvatarOsStep.LEAD_MAGNET || step == AvatarOsStep.REFERRAL_PARTNERS;
        if (!links.isEmpty() && !takesLinks) throw ApiException.badRequest(step.label + " doesn't take links");

        Map<String, Object> item = null;
        if (req.fromWorkId() != null) item = pickedItem(companyId, step, req.fromWorkId(), req.itemIndex());
        String idea = trim(req.idea());
        String source = trim(req.source());
        switch (step) {
            case LEAD_MAGNET -> {
                if (item == null && idea == null) throw ApiException.badRequest("Pick an idea from the list or describe your own");
            }
            case STORY_TIME -> {
                if (item == null && source == null) throw ApiException.badRequest("Paste a rough story, upload a recording, or pick one from the story bank");
            }
            case REFERRAL_PARTNERS -> {
                if (links.isEmpty()) throw ApiException.badRequest("Add at least one partner's web page");
            }
            default -> { }
        }
        // Read the pages now, so a refused or unreadable link is reported straight away and a retry reads the same text.
        List<Page> pages = new ArrayList<>();
        for (String url : links) {
            try {
                Extracted page = intake.fromLink(url, null);
                pages.add(new Page(url, page.title(), AvatarRunner.cut(page.text(), AvatarOsInputs.MAX_PAGE), page.note()));
            } catch (ApiException e) {
                throw ApiException.badRequest("Couldn't read " + url + ": " + e.getMessage());
            }
        }

        if (req.avatarRunId() != null && inputs.savedAvatar(company.getTenantId(), companyId, req.avatarRunId()).isEmpty()) {
            throw ApiException.badRequest("Choose one of this customer's saved avatars");
        }

        AvatarOsWork work = new AvatarOsWork();
        work.setCompanyId(companyId);
        work.setStep(step);
        work.setAvatarRunId(req.avatarRunId());
        work.setTitle(title(req.title(), step, item, idea));
        work.setInputsJson(inputs.write(new Given(trim(req.notes()), idea, source, pages, item, req.fromWorkId())));
        work.setStartedAt(Instant.now());
        if (step == AvatarOsStep.STORY_MINER) {
            // A conversation first; the story bank is written when the owner asks for it.
            work.setStatus(AvatarOsWork.READY);
            work = works.save(work);
            saveMessage(work, AvatarOsMessage.ASSISTANT, STORY_MINER_OPENING);
            audit.record("AVATAR_OS_STARTED", "AvatarOsWork", String.valueOf(work.getId()), step.label + " for " + company.getName());
            return detail(work);
        }
        work.setStatus(AvatarOsWork.RUNNING);
        work = works.save(work);
        audit.record("AVATAR_OS_STARTED", "AvatarOsWork", String.valueOf(work.getId()), step.label + " for " + company.getName());
        WorkDetail started = detail(work);
        runner.submit(company.getTenantId(), work.getId());
        return started;
    }

    /** Tries a failed run again with the same material. */
    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST')")
    public WorkDetail retry(Long workId) {
        AvatarOsWork work = ownedWork(workId);
        if (works.existsByTenantIdAndCompanyIdAndStepAndStatus(work.getTenantId(), work.getCompanyId(), work.getStep(), AvatarOsWork.RUNNING)) {
            throw ApiException.conflict(work.getStep().label + " is already being written for this customer");
        }
        if (works.claimFailed(work.getTenantId(), workId, Instant.now()) == 0) {
            throw ApiException.conflict("Only a run that failed can be tried again");
        }
        runner.submit(work.getTenantId(), workId);
        return detail(ownedWork(workId));
    }

    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST')")
    public WorkDetail edit(Long workId, String section, String body) {
        AvatarOsWork work = settled(workId);
        AvatarOsOutput output = AvatarOsOutput.parse(work.getOutputJson());
        if (output.isEmpty()) throw ApiException.badRequest("This step hasn't been written yet");
        try {
            work.setOutputJson(output.withEdit(section.strip(), body.strip()).toJson());
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("There's no section called \"" + section + "\"");
        }
        work = works.save(work);
        audit.record("AVATAR_OS_EDITED", "AvatarOsWork", String.valueOf(workId), work.getStep().label + ": " + section);
        return detail(work);
    }

    /**
     * Later steps read this run. For brand story and positioning, every AI call for the customer
     * gets it too, through the identity block.
     */
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public WorkDetail useForCustomer(Long workId) {
        AvatarOsWork work = settled(workId);
        AvatarOsOutput output = AvatarOsOutput.parse(work.getOutputJson());
        if (!AvatarOsWork.READY.equals(work.getStatus()) || output.isEmpty()) {
            throw ApiException.badRequest("Only a finished step can be used");
        }
        for (AvatarOsWork other : works.findByTenantIdAndCompanyIdAndStepOrderByIdDesc(work.getTenantId(), work.getCompanyId(), work.getStep())) {
            if (other.isInUse() && !other.getId().equals(workId)) {
                other.setInUse(false);
                works.save(other);
            }
        }
        work.setInUse(true);
        work = works.save(work);
        if (work.getStep() == AvatarOsStep.POSITIONING) profiles.saveMessaging(work.getCompanyId(), identityText(work), null);
        if (work.getStep() == AvatarOsStep.BRAND_STORY) profiles.saveMessaging(work.getCompanyId(), null, identityText(work));
        audit.record("AVATAR_OS_USED", "AvatarOsWork", String.valueOf(workId), work.getStep().label + ": " + work.getTitle());
        return detail(work);
    }

    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public void delete(Long workId) {
        AvatarOsWork work = settled(workId);
        if (work.isInUse() && work.getStep() == AvatarOsStep.POSITIONING) profiles.saveMessaging(work.getCompanyId(), "", null);
        if (work.isInUse() && work.getStep() == AvatarOsStep.BRAND_STORY) profiles.saveMessaging(work.getCompanyId(), null, "");
        works.delete(work);
        audit.record("AVATAR_OS_DELETED", "AvatarOsWork", String.valueOf(workId), work.getStep().label + ": " + work.getTitle());
    }

    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public void saveOffer(Long companyId, String text) {
        owned(companyId);
        profiles.saveOfferDetails(companyId, text);
    }

    /** Skips the core offer for now (or takes the skip back); saving an offer later clears it. */
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public void skipOffer(Long companyId, boolean skipped) {
        owned(companyId);
        profiles.skipOffer(companyId, skipped);
    }

    /**
     * Drafts the core offer from the customer's website: its home page and up to {@value #OFFER_SITE_PAGES} - 1 pages it
     * links to (services, pricing, FAQ, reviews, and the terms, privacy and legal pages), with what the profile and GHL
     * already say in the identity block. When the site can't be read (a bot check, for one), the owner can paste its
     * text instead. Nothing is saved: the owner checks it, fills in what the pages didn't say and saves it.
     */
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public OfferDraft draftOffer(Long companyId, String pastedText) {
        long started = System.currentTimeMillis();
        log.info("Offer draft for company {}: start ({})", companyId,
                AvatarOsInputs.blank(pastedText) ? "from the website" : "from " + pastedText.length() + " pasted characters");
        try {
            OfferDraft draft = writeOfferDraft(companyId, pastedText);
            log.info("Offer draft for company {}: done in {} ms from {} ({}), {} characters", companyId,
                    System.currentTimeMillis() - started, draft.source(), draft.note(), draft.text().length());
            return draft;
        } catch (ApiException e) {
            log.warn("Offer draft for company {}: refused after {} ms: {}", companyId, System.currentTimeMillis() - started, e.getMessage());
            throw e;
        } catch (RuntimeException | Error e) {
            log.error("Offer draft for company {}: failed after {} ms", companyId, System.currentTimeMillis() - started, e);
            throw e;
        }
    }

    private OfferDraft writeOfferDraft(Long companyId, String pastedText) {
        Company company = owned(companyId);
        String source;
        String pages;
        String note;
        if (!AvatarOsInputs.blank(pastedText)) {
            source = "pasted text";
            pages = pastedText.strip();
            note = "Drafted from the text you pasted";
        } else {
            if (AvatarOsInputs.blank(company.getWebsite())) {
                throw ApiException.badRequest("Add " + company.getName() + "'s website on their customer page first, paste its text, or write the offer yourself");
            }
            String url = company.getWebsite().strip();
            if (!url.matches("(?i)^https?://.*")) url = "https://" + url;
            log.info("Offer draft for company {}: reading {}", companyId, url);
            Extracted site = intake.fromSite(url, company.getName(), OFFER_SITE_PAGES, OFFER_SITE_MAX, SourceIntake.OFFER_PAGES);
            log.info("Offer draft for company {}: {} ({} characters)", companyId, site.note(),
                    site.text() == null ? 0 : site.text().length());
            if (site.text() == null || site.text().isBlank()) {
                throw ApiException.badRequest("The website had no readable text (it may be built with JavaScript only); paste its text instead");
            }
            source = url;
            pages = site.text().strip();
            note = site.note();
        }
        String text;
        try (AiCallScope scope = AiCallScope.forCompany(companyId)) {
            text = ai.generate(prompts.forCoreOfferDraft(identity.identityBlock(company.getTenantId(), companyId),
                    source, AvatarRunner.cut(pages, OFFER_SITE_MAX))).text();
        }
        if (text == null || text.isBlank()) throw ApiException.badRequest("The AI returned no draft. Try again.");
        audit.record("CUSTOMER_OFFER_DRAFTED", "Company", String.valueOf(companyId), "From " + source);
        return new OfferDraft(AvatarRunner.cut(text.strip(), 10_000), source, note);
    }

    /** Website pages read for the core offer draft (the home page included) and the most text kept from them. */
    static final int OFFER_SITE_PAGES = 10;
    static final int OFFER_SITE_MAX = 60_000;

    /** Reads an uploaded file (text, PDF, Word, or a recording, which is transcribed) for the owner to check and paste in. */
    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST')")
    public FileText readFile(Long companyId, String filename, String mimeType, byte[] bytes) {
        owned(companyId);
        Extracted e = intake.fromFile(companyId, filename, mimeType, bytes, null);
        return new FileText(e.title(), AvatarRunner.cut(e.text(), 60_000), e.note());
    }

    // ---- chat steps ------------------------------------------------------------------------

    /** One message in Story Miner, or a follow-up question on finished referral partners. */
    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST')")
    public WorkDetail chat(Long workId, String message) {
        AvatarOsWork work = settled(workId);
        if (!work.getStep().chat) throw ApiException.badRequest(work.getStep().label + " isn't a conversation");
        if (work.getStep() == AvatarOsStep.REFERRAL_PARTNERS
                && (!AvatarOsWork.READY.equals(work.getStatus()) || AvatarOsOutput.parse(work.getOutputJson()).isEmpty())) {
            throw ApiException.badRequest("Wait for the partner assessment before asking follow-up questions");
        }
        AvatarOsChats.Conversation conversation = chats.conversation(work.getTenantId(), workId);
        saveMessage(work, AvatarOsMessage.USER, message.strip());
        Map<String, String> data = inputs.data(work);
        if (work.getStep() == AvatarOsStep.REFERRAL_PARTNERS) {
            data.put("your referral partner assessment", AvatarOsOutput.parse(work.getOutputJson()).fullText());
        }
        String reply;
        try (AiCallScope scope = AiCallScope.forCompany(work.getCompanyId())) {
            reply = ai.generate(prompts.forAvatarOsChat(work.getStep().name(),
                    inputs.identityBlock(work), data, conversation.turns(),
                    conversation.omitted(), message)).text();
        }
        saveMessage(work, AvatarOsMessage.ASSISTANT, reply == null || reply.isBlank() ? "(No answer — try again.)" : reply.strip());
        return detail(ownedWork(workId));
    }

    /** Story Miner: writes the story bank from the conversation so far, in the background. */
    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST')")
    public WorkDetail writeUp(Long workId) {
        AvatarOsWork work = settled(workId);
        if (work.getStep() != AvatarOsStep.STORY_MINER) throw ApiException.badRequest("Only Story Miner is written up");
        long answers = messages.findByTenantIdAndWorkIdOrderByIdAsc(work.getTenantId(), workId).stream()
                .filter(m -> AvatarOsMessage.USER.equals(m.getRole())).count();
        if (answers < 2) throw ApiException.badRequest("Answer at least two questions first, so there are stories to write up");
        if (works.existsByTenantIdAndCompanyIdAndStepAndStatus(work.getTenantId(), work.getCompanyId(), work.getStep(), AvatarOsWork.RUNNING)) {
            throw ApiException.conflict("A story bank is already being written for this customer");
        }
        work.setStatus(AvatarOsWork.RUNNING);
        work.setNote(null);
        work.setStartedAt(Instant.now());
        work = works.save(work);
        audit.record("AVATAR_OS_WRITE_UP", "AvatarOsWork", String.valueOf(workId), work.getTitle());
        WorkDetail started = detail(work);
        runner.submit(work.getTenantId(), workId);
        return started;
    }

    // ---- hand-offs to the Asset Generator ----------------------------------------------------

    /** The lead magnet as an eBook draft (it becomes a PDF once approved). */
    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST')")
    public AssetResponse toEbook(Long workId) {
        AvatarOsWork work = leadMagnet(workId);
        AvatarOsOutput out = AvatarOsOutput.parse(work.getOutputJson());
        AssetResponse draft = generation.draftFromText(work.getCompanyId(), AssetType.EBOOK, work.getTitle(), ebookText(work, out));
        audit.record("AVATAR_OS_TO_EBOOK", "AvatarOsWork", String.valueOf(workId), "eBook draft " + draft.id());
        return draft;
    }

    /** A landing page draft where visitors leave their details to get the lead magnet. */
    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST')")
    public AssetResponse toLandingPage(Long workId, String notes) {
        AvatarOsWork work = leadMagnet(workId);
        String brief = "A landing page where visitors leave their details to get the free \"" + oneLine(work.getTitle())
                + "\". Lead with its promise; the call to action is to get it now.";
        AssetResponse draft = generation.generateWithData(work.getCompanyId(), AssetType.LANDING_PAGE, brief,
                handoffData(work, notes, false)).english();
        audit.record("AVATAR_OS_TO_LANDING_PAGE", "AvatarOsWork", String.valueOf(workId), "Landing page draft " + draft.id());
        return draft;
    }

    /** An email sequence draft for people who downloaded the lead magnet. */
    @PreAuthorize("hasAnyRole('OWNER','ADMIN','STRATEGIST')")
    public AssetResponse toEmails(Long workId, String notes) {
        AvatarOsWork work = leadMagnet(workId);
        String brief = "Seven emails for people who just downloaded the free \"" + oneLine(work.getTitle()) + "\": 1 delivers it "
                + "with a quick win, 2 tells the founder's story, 3 digs into the problem, 4 answers the biggest objection, "
                + "5 shares proof, 6 makes the offer, 7 is a last call. Space them a day or two apart.";
        AssetResponse draft = generation.generateWithData(work.getCompanyId(), AssetType.EMAIL_SEQUENCE, brief,
                handoffData(work, notes, true)).english();
        audit.record("AVATAR_OS_TO_EMAILS", "AvatarOsWork", String.valueOf(workId), "Email sequence draft " + draft.id());
        return draft;
    }

    // ---- helpers ---------------------------------------------------------------------------

    /** What goes into the identity block when brand story or positioning is chosen: the summary and the key sections. */
    static String identityText(AvatarOsWork work) {
        AvatarOsOutput out = AvatarOsOutput.parse(work.getOutputJson());
        List<String> keys = work.getStep() == AvatarOsStep.POSITIONING
                ? List.of("Positioning statement", "Best-fit customer", "What's unique", "Words to avoid")
                : List.of("One-liner", "Hero and what they want", "The problem", "The guide", "Transformation");
        StringBuilder b = new StringBuilder(out.summary());
        for (String key : keys) {
            String body = out.section(key);
            if (body != null && !body.isBlank()) b.append("\n\n").append(key).append(":\n").append(body.strip());
        }
        return AvatarRunner.cut(b.toString().strip(), MAX_IDENTITY_PART);
    }

    private String handoffData(AvatarOsWork lead, String notes, boolean emails) {
        AvatarOsOutput out = AvatarOsOutput.parse(lead.getOutputJson());
        StringBuilder b = new StringBuilder("The free lead magnet: ").append(oneLine(lead.getTitle())).append('\n');
        if (!out.summary().isBlank()) b.append("What it promises: ").append(out.summary()).append('\n');
        for (String key : List.of("Title and subtitle", "Introduction", "Quick win", "Next step")) {
            String body = out.section(key);
            if (body != null) b.append("\n").append(key).append(":\n").append(AvatarRunner.cut(body.strip(), 3_000)).append('\n');
        }
        inputs.chosen(lead.getTenantId(), lead.getCompanyId(), AvatarOsStep.BRAND_STORY).ifPresent(w -> {
            String hero = AvatarOsOutput.parse(w.getOutputJson()).section("Website hero");
            if (hero != null) b.append("\nBrand story, website hero:\n").append(hero.strip()).append('\n');
        });
        inputs.chosen(lead.getTenantId(), lead.getCompanyId(), AvatarOsStep.POSITIONING).ifPresent(w -> {
            String angles = AvatarOsOutput.parse(w.getOutputJson()).section("Three angles to test");
            if (angles != null) b.append("\nPositioning, angles to test:\n").append(angles.strip()).append('\n');
        });
        if (emails) {
            inputs.chosen(lead.getTenantId(), lead.getCompanyId(), AvatarOsStep.STORY_TIME).ifPresent(w -> {
                String story = AvatarOsOutput.parse(w.getOutputJson()).section("Email story");
                if (story != null) b.append("\nA true story to use in email 2:\n").append(story.strip()).append('\n');
            });
        }
        if (notes != null && !notes.isBlank()) b.append("\nThe owner's notes (sales page or offer details):\n").append(notes.strip()).append('\n');
        return b.toString().strip();
    }

    /** The lead magnet in the eBook layout the PDF reads: '# ' title, a line on who it's for, '## ' sections. */
    static String ebookText(AvatarOsWork work, AvatarOsOutput out) {
        String head = out.section("Title and subtitle");
        String title = work.getTitle();
        String subtitle = null;
        if (head != null) {
            for (String line : head.split("\n")) {
                String l = line.replace("*", "").strip();
                if (l.regionMatches(true, 0, "Title:", 0, 6)) title = l.substring(6).strip();
                if (l.regionMatches(true, 0, "Subtitle:", 0, 9)) subtitle = l.substring(9).strip();
            }
        }
        StringBuilder b = new StringBuilder("# ").append(oneLine(title)).append("\n\n");
        if (subtitle != null && !subtitle.isBlank()) b.append(subtitle).append("\n\n");
        appendSection(b, "Introduction", out.section("Introduction"));
        appendSection(b, "The essentials", out.section("The content"));
        appendSection(b, "Quick win", out.section("Quick win"));
        appendSection(b, "Next step", out.section("Next step"));
        return b.toString().strip();
    }

    private static void appendSection(StringBuilder b, String heading, String body) {
        if (body == null || body.isBlank()) return;
        b.append("## ").append(heading).append("\n\n").append(body.strip()).append("\n\n");
    }

    private AvatarOsWork leadMagnet(Long workId) {
        AvatarOsWork work = settled(workId);
        if (work.getStep() != AvatarOsStep.LEAD_MAGNET) throw ApiException.badRequest("Only a lead magnet can be handed on");
        if (!AvatarOsWork.READY.equals(work.getStatus()) || AvatarOsOutput.parse(work.getOutputJson()).isEmpty()) {
            throw ApiException.badRequest("Wait for the lead magnet to be written");
        }
        return work;
    }

    /** The idea or story picked from an earlier run's list: same customer, the right step, a real index. */
    private Map<String, Object> pickedItem(Long companyId, AvatarOsStep step, Long fromWorkId, Integer index) {
        AvatarOsStep from = switch (step) {
            case LEAD_MAGNET -> AvatarOsStep.LEAD_MAGNET_IDEAS;
            case STORY_TIME -> AvatarOsStep.STORY_MINER;
            default -> throw ApiException.badRequest(step.label + " doesn't take an item from a list");
        };
        AvatarOsWork source = ownedWork(fromWorkId);
        if (!source.getCompanyId().equals(companyId) || source.getStep() != from) {
            throw ApiException.badRequest("Pick from this customer's " + from.label.toLowerCase());
        }
        List<Map<String, Object>> items = AvatarOsOutput.parse(source.getOutputJson()).items();
        if (index == null || index < 0 || index >= items.size()) throw ApiException.badRequest("That item isn't in the list");
        return items.get(index);
    }

    private static String title(String given, AvatarOsStep step, Map<String, Object> item, String idea) {
        String t = trim(given);
        if (t == null && item != null && item.get("title") != null) t = String.valueOf(item.get("title"));
        if (t == null && idea != null) t = idea.length() <= 80 ? idea : idea.substring(0, 80) + "…";
        if (t == null) t = step.label;
        t = oneLine(t);
        return t.length() <= 200 ? t : t.substring(0, 200);
    }

    private WorkDetail detail(AvatarOsWork w) {
        AvatarOsProfile profile = profiles.avatarOsProfile(w.getTenantId(), w.getCompanyId());
        List<Message> msgs = messages.findByTenantIdAndWorkIdOrderByIdAsc(w.getTenantId(), w.getId()).stream()
                .map(m -> new Message(m.getId(), m.getRole(), m.getContent(), m.getCreatedAt())).toList();
        return new WorkDetail(summary(w, profile, msgs.size()), w.getCompanyId(), inputs.given(w),
                AvatarOsOutput.parse(w.getOutputJson()), msgs);
    }

    private WorkSummary summary(AvatarOsWork w, AvatarOsProfile profile) {
        return summary(w, profile, w.getStep().chat ? messages.countByTenantIdAndWorkId(w.getTenantId(), w.getId()) : 0);
    }

    private WorkSummary summary(AvatarOsWork w, AvatarOsProfile profile, long messageCount) {
        boolean hasOutput = !AvatarOsOutput.parse(w.getOutputJson()).isEmpty();
        String saved = w.getStep() == AvatarOsStep.POSITIONING ? profile.positioning()
                : w.getStep() == AvatarOsStep.BRAND_STORY ? profile.brandStory() : null;
        boolean live = w.isInUse() && (!w.getStep().feedsIdentity() || (hasOutput && Objects.equals(identityText(w), saved)));
        return new WorkSummary(w.getId(), w.getStep(), w.getTitle(), w.getStatus(), w.isInUse(), live, hasOutput,
                messageCount, w.getNote(), w.getCreatedAt(), w.getAvatarRunId());
    }

    /** A saved avatar's name, from the fields read from its final avatar; null when not read. */
    private static String avatarName(AvatarRun r) {
        if (r.getFieldsJson() == null) return null;
        try {
            var node = new com.fasterxml.jackson.databind.ObjectMapper().readTree(r.getFieldsJson()).path("name");
            return node.isTextual() && !node.asText().isBlank() ? node.asText().strip() : null;
        } catch (Exception e) {
            return null;
        }
    }

    private void saveMessage(AvatarOsWork work, String role, String content) {
        AvatarOsMessage m = new AvatarOsMessage();
        m.setWorkId(work.getId());
        m.setRole(role);
        m.setContent(content);
        messages.save(m);
    }

    private AvatarOsWork settled(Long workId) {
        AvatarOsWork work = ownedWork(workId);
        if (AvatarOsWork.RUNNING.equals(work.getStatus())) throw ApiException.conflict("This step is still being written");
        return work;
    }

    private static String trim(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }

    private static String oneLine(String s) {
        return s == null ? "" : s.replaceAll("[\\p{Cntrl}\\u2028\\u2029]", " ").replaceAll("\\s+", " ").strip();
    }

    private Company owned(Long companyId) {
        return TenantGuard.owned(companies.findById(companyId))
                .orElseThrow(() -> ApiException.notFound("Company not found"));
    }

    private AvatarOsWork ownedWork(Long workId) {
        return TenantGuard.owned(works.findById(workId))
                .orElseThrow(() -> ApiException.notFound("Avatar OS step not found"));
    }
}
