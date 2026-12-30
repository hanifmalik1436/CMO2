package com.cmo2.assets.sms;

import com.cmo2.assets.domain.Asset;
import com.cmo2.assets.domain.AssetDeployment;
import com.cmo2.assets.domain.AssetStatus;
import com.cmo2.assets.domain.AssetType;
import com.cmo2.assets.domain.DeploymentStatus;
import com.cmo2.assets.domain.Language;
import com.cmo2.assets.dto.AssetDtos.DeploymentResponse;
import com.cmo2.assets.dto.AssetDtos.SmsManyChat;
import com.cmo2.assets.dto.AssetDtos.SmsManyChatPushResponse;
import com.cmo2.assets.dto.AssetDtos.SmsOptionsResponse;
import com.cmo2.assets.dto.AssetDtos.SmsPushRequest;
import com.cmo2.assets.dto.AssetDtos.SmsPushResponse;
import com.cmo2.assets.dto.AssetDtos.SmsSlotHolder;
import com.cmo2.assets.dto.AssetDtos.SmsText;
import com.cmo2.assets.events.AssetPublishedEvent;
import com.cmo2.assets.repository.AssetDeploymentRepository;
import com.cmo2.assets.repository.AssetRepository;
import com.cmo2.assets.service.ApprovalService;
import com.cmo2.assets.sms.SmsChannels.SmsChannel;
import com.cmo2.assets.sms.SmsContent.Sms;
import com.cmo2.customers.service.LeadCaptureService;
import com.cmo2.integrations.core.Platform;
import com.cmo2.integrations.gohighlevel.GhlApiException;
import com.cmo2.integrations.gohighlevel.GhlCustomValues.Slot;
import com.cmo2.integrations.gohighlevel.GhlPostUnconfirmedException;
import com.cmo2.integrations.manychat.ManyChatService;
import com.cmo2.integrations.manychat.ManyChatService.Pushed;
import com.cmo2.shared.audit.AuditService;
import com.cmo2.shared.exceptions.ApiException;
import com.cmo2.shared.tenancy.TenantGuard;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Stage 1 (Innovation), publishing: an approved SMS Campaign's texts go into fixed GHL custom
 * values ({@code CMO2 SMS 1…10}) that one GHL workflow sends, so GHL's own number, A2P
 * registration, STOP handling and do-not-disturb apply. CMO² never sends the texts itself. A push
 * over another campaign whose contacts may still be mid-drip needs the owner's confirmation.
 * Optionally the texts also go into the customer's ManyChat bot fields for a broadcast there.
 */
@Service
public class SmsPublisher {

    static final String TARGET = "GHL_CUSTOM_VALUES";
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH).withZone(ZoneOffset.UTC);

    private final AssetRepository assets;
    private final AssetDeploymentRepository deployments;
    private final SmsChannels channels;
    private final ManyChatService manyChat;
    private final AuditService audit;
    private final ApplicationEventPublisher events;
    private final ObjectMapper json;
    private final LeadCaptureService capture;

    public SmsPublisher(AssetRepository assets, AssetDeploymentRepository deployments, SmsChannels channels,
                        ManyChatService manyChat, AuditService audit, ApplicationEventPublisher events, ObjectMapper json,
                        LeadCaptureService capture) {
        this.assets = assets;
        this.deployments = deployments;
        this.channels = channels;
        this.manyChat = manyChat;
        this.audit = audit;
        this.events = events;
        this.json = json;
        this.capture = capture;
    }

    // ------------------------------------------------------------------ options

    @Transactional(readOnly = true, noRollbackFor = GhlApiException.class)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public SmsOptionsResponse options(Long assetId) {
        Asset asset = sms(assetId);
        SmsContent c = content(asset);
        boolean es = spanish(asset);
        Long company = asset.getCompanyId();
        Optional<LeadCaptureService.Link> link = link(asset, c);
        String url = link.map(LeadCaptureService.Link::url).orElse(null);
        String problem = c.problem(url);
        SmsChannel channel = channels.forCompany(company);
        List<String> problems = new ArrayList<>();

        List<String> numbers = List.of();
        try {
            numbers = channel.smsNumbers(company);
        } catch (GhlApiException e) {
            problems.add("Phone numbers: " + e.getMessage());
        }
        Map<String, String> keys = new LinkedHashMap<>();
        if (channel.live()) {
            try {
                for (Slot s : channel.slots(company)) keys.put(s.name().strip().toLowerCase(Locale.ROOT), s.fieldKey());
            } catch (GhlApiException e) {
                problems.add("Custom values: " + e.getMessage());
            }
        }
        // Field keys GHL reported at the last push are used when the list above couldn't be read (or in the demo).
        Optional<ObjectNode> held = latestPush(asset).map(p -> p.settings);
        held.ifPresent(s -> s.path("slots").forEach(n ->
                keys.putIfAbsent(n.path("name").asText("").toLowerCase(Locale.ROOT), blankToNull(n.path("fieldKey").asText(null)))));

        int count = problem == null ? c.texts().size() : 0;
        List<String> recipe = count == 0 ? List.of() : ghlRecipe(c, es, keys);
        Optional<ManyChatService.Status> mc = manyChat.statusIfConnected(company);
        SmsManyChat manyChatView = new SmsManyChat(mc.isPresent(), mc.map(ManyChatService.Status::pageName).orElse(null),
                mc.map(ManyChatService.Status::keyLast4).orElse(null), mc.map(ManyChatService.Status::lastPushAssetId).orElse(null),
                mc.map(ManyChatService.Status::lastPushAt).orElse(null), count == 0 ? List.of() : manyChatFields(c, es),
                count == 0 ? List.of() : manyChatRecipe(c, es));
        return new SmsOptionsResponse(channel.live(), c.name(), es ? "es" : "en", c.dripDays(), texts(c, url), problem,
                c.warnings(url), numbers, problems, slotPrefix(es), startTag(es), holder(asset), recipe, manyChatView,
                latest(assetId).map(DeploymentResponse::of).orElse(null), url, link.map(l -> l.mode().name()).orElse("NONE"),
                c.usesLink());
    }

    // ------------------------------------------------------------------ push to GHL

    @Transactional(noRollbackFor = GhlApiException.class)
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public SmsPushResponse pushToGhl(Long assetId, SmsPushRequest request) {
        Asset asset = sms(assetId);
        SmsContent c = content(asset);
        Optional<LeadCaptureService.Link> link = link(asset, c);
        String url = link.map(LeadCaptureService.Link::url).orElse(null);
        String problem = c.problem(url);
        if (problem != null) throw ApiException.badRequest(problem);
        boolean es = spanish(asset);
        Long company = asset.getCompanyId();
        String ref = "asset:" + assetId;
        SmsChannel channel = channels.forCompany(company);
        Instant now = Instant.now();

        Optional<Push> previous = latestPush(asset);
        if (previous.isPresent() && !previous.get().assetId.equals(assetId) && previous.get().activeAt(now)
                && (request == null || !request.confirmOverwrite())) {
            Push p = previous.get();
            throw ApiException.conflict("\"" + p.campaign + "\" was pushed to these GHL slots on " + DATE.format(p.pushedAt)
                    + " and its drip lasts " + p.dripDays + " days, so some contacts may still be in it. They would get this "
                    + "campaign's texts from their next step on. Confirm to replace it anyway.");
        }

        Map<String, Slot> existing = new LinkedHashMap<>();
        try {
            for (Slot s : channel.slots(company)) existing.putIfAbsent(s.name().strip().toLowerCase(Locale.ROOT), s);
        } catch (GhlApiException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "GoHighLevel: couldn't read the custom values (" + e.getMessage() + ")");
        }

        List<String> warnings = new ArrayList<>();
        ArrayNode slots = json.createArrayNode();
        int saved = 0;
        for (int i = 0; i < c.texts().size(); i++) {
            String name = slotPrefix(es) + " " + (i + 1);
            if (save(channel, company, name, SmsContent.forGhl(c.texts().get(i).text(), url), existing, slots, warnings, ref)) saved++;
        }
        String label = c.name() + " · asset " + assetId + " · pushed " + DATE.format(now);
        save(channel, company, slotPrefix(es) + " campaign", label, existing, slots, warnings, ref);

        ObjectNode settings = json.createObjectNode()
                .put("target", TARGET).put("slotPrefix", slotPrefix(es)).put("campaign", c.name())
                .put("texts", c.texts().size()).put("dripDays", c.dripDays()).put("pushedAt", now.toString());
        settings.set("slots", slots);
        if (c.usesLink()) settings.put("captureLink", url).put("captureMode", link.get().mode().name());

        List<String> notes = new ArrayList<>();
        previous.filter(p -> p.texts > c.texts().size()).ifPresent(p -> notes.add("The last campaign in these slots had "
                + p.texts + " texts and this one has " + c.texts().size() + ". Remove the workflow's steps for "
                + slotPrefix(es) + " " + (c.texts().size() + 1) + (p.texts > c.texts().size() + 1 ? "–" + p.texts : "")
                + ", or contacts get the old texts there."));

        settings.set("notes", json.valueToTree(notes));

        AssetDeployment d = new AssetDeployment();
        d.setAssetId(assetId);
        d.setPlatform(Platform.GOHIGHLEVEL);
        d.setAudienceTag(startTag(es));
        d.setScheduledCount(saved);
        d.setFailedCount(c.texts().size() - saved);
        boolean complete = saved == c.texts().size();
        d.setStatus(complete ? DeploymentStatus.ACCEPTED : DeploymentStatus.FAILED);
        if (!warnings.isEmpty()) {
            d.setErrorMessage(clip((complete ? "The texts are in GHL, but " : "Not every text reached GHL: ")
                    + String.join("; ", warnings) + ". Push again to retry.", 1000));
        }
        if (complete) d.setDeployedAt(now);
        d.setSettingsJson(settings.toString());
        d = deployments.save(d);
        if (complete && asset.getStatus() != AssetStatus.DEPLOYED) {
            // The texts are live in GHL: the workflow sends them as soon as a contact joins.
            asset.setStatus(AssetStatus.DEPLOYED);
            assets.save(asset);
            events.publishEvent(new AssetPublishedEvent(asset.getTenantId(), company, assetId, now));
        }
        audit.record(complete ? "ASSET_PUBLISHED" : "ASSET_PUBLISH_FAILED", "Asset", String.valueOf(assetId),
                "SMS campaign \"" + c.name() + "\" → GHL custom values " + slotPrefix(es) + " 1–" + c.texts().size()
                        + " (" + saved + " saved)" + (previous.isPresent() && !previous.get().assetId.equals(assetId)
                        ? ", replacing asset " + previous.get().assetId : ""));
        return new SmsPushResponse(DeploymentResponse.of(d), notes);
    }

    /** Updates or creates one slot; a refusal becomes a warning. Returns whether the value is in GHL. */
    private static boolean save(SmsChannel channel, Long company, String name, String value, Map<String, Slot> existing,
                                ArrayNode slots, List<String> warnings, String ref) {
        Slot old = existing.get(name.toLowerCase(Locale.ROOT));
        try {
            Slot slot;
            if (old != null) {
                if (!Objects.equals(old.value(), value)) channel.update(company, old.id(), old.name() == null || old.name().isBlank() ? name : old.name(), value, ref);
                slot = old;
            } else {
                slot = channel.create(company, name, value, ref);
            }
            slots.addObject().put("name", name).put("id", slot.id()).put("fieldKey", slot.fieldKey());
            return true;
        } catch (GhlPostUnconfirmedException e) {
            warnings.add(name + ": GHL didn't confirm creating it (" + e.getMessage() + "); check the custom values, "
                    + "then push again (an existing slot is updated, not created twice)");
        } catch (ApiException e) { // a GHL refusal, or a value GHL would refuse
            warnings.add(name + ": " + e.getMessage());
        }
        return false;
    }

    // ------------------------------------------------------------------ push to ManyChat

    @Transactional
    @PreAuthorize("hasAnyRole('OWNER','ADMIN')")
    public SmsManyChatPushResponse pushToManyChat(Long assetId) {
        Asset asset = sms(assetId);
        SmsContent c = content(asset);
        String url = link(asset, c).map(LeadCaptureService.Link::url).orElse(null);
        String problem = c.problem(url);
        if (problem != null) throw ApiException.badRequest(problem);
        boolean es = spanish(asset);
        LinkedHashMap<String, String> values = new LinkedHashMap<>();
        List<String> fields = manyChatFields(c, es);
        for (int i = 0; i < c.texts().size(); i++) values.put(fields.get(i), SmsContent.forManyChat(c.texts().get(i).text(), url));
        values.put(fields.get(fields.size() - 1), c.name() + " · asset " + assetId + " · pushed " + DATE.format(Instant.now()));
        Pushed pushed = manyChat.pushBotFields(asset.getCompanyId(), assetId, values);
        audit.record("SMS_PUSHED_MANYCHAT", "Asset", String.valueOf(assetId), "SMS campaign \"" + c.name() + "\" → ManyChat bot fields "
                + fields.get(0) + "…" + (pushed.pageName() == null ? "" : " (" + pushed.pageName() + ")"));
        List<String> notes = new ArrayList<>();
        if (c.texts().stream().anyMatch(s -> !SmsContent.withLink(s.text(), url).equals(SmsContent.forManyChat(s.text(), url)))) {
            notes.add("A bot field holds one value for everyone, so {{first_name}} was left out of the ManyChat copies.");
        }
        return new SmsManyChatPushResponse(pushed.pageName(), pushed.fields(), manyChatRecipe(c, es), notes);
    }

    // ------------------------------------------------------------------ recipes

    /** How to build the one GHL workflow that sends whatever campaign is in the slots. */
    static List<String> ghlRecipe(SmsContent c, boolean es, Map<String, String> keys) {
        List<String> steps = new ArrayList<>();
        steps.add("In GHL open Automation → Workflows and create a workflow from scratch (once: it sends whatever campaign "
                + "CMO² last pushed to these slots).");
        steps.add("Trigger: Contact Tag added, tag \"" + startTag(es) + "\".");
        int day = 0;
        for (int i = 0; i < c.texts().size(); i++) {
            Sms s = c.texts().get(i);
            int d = s.day() == null ? day : s.day();
            if (d > day) steps.add("Wait " + (d - day) + " day" + (d - day == 1 ? "" : "s") + ".");
            day = d;
            String name = slotPrefix(es) + " " + (i + 1);
            steps.add("Send SMS with the message " + mergeField(name, keys.get(name.toLowerCase(Locale.ROOT))) + ".");
        }
        steps.add("Save and publish the workflow. To start the campaign, add the tag \"" + startTag(es) + "\" to contacts "
                + "(one by one, or as a bulk action from a smart list). GHL sends from the sub-account's number and handles "
                + "STOP replies, do-not-disturb and quiet hours.");
        return steps;
    }

    /** The field to paste: GHL's own fieldKey when known, otherwise the key GHL makes from the name. */
    static String mergeField(String name, String fieldKey) {
        if (fieldKey != null && fieldKey.contains("{{")) return fieldKey.strip();
        String key = fieldKey != null && !fieldKey.isBlank() ? fieldKey.strip()
                : name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^_|_$", "");
        if (!key.startsWith("custom_values.")) key = "custom_values." + key;
        return "{{ " + key + " }}";
    }

    static List<String> manyChatFields(SmsContent c, boolean es) {
        String prefix = es ? "cmo2_sms_es_" : "cmo2_sms_";
        List<String> out = new ArrayList<>();
        for (int i = 1; i <= c.texts().size(); i++) out.add(prefix + i);
        out.add(prefix + "campaign");
        return out;
    }

    static List<String> manyChatRecipe(SmsContent c, boolean es) {
        List<String> fields = manyChatFields(c, es);
        List<String> steps = new ArrayList<>();
        steps.add("In ManyChat open Broadcasting → New Broadcast and choose SMS.");
        steps.add("Write the message by inserting the bot field " + fields.get(0) + " ({+} → Bot field), or paste the text.");
        steps.add("Choose the audience (only contacts who opted in to SMS can get it) and send it, or schedule it.");
        if (c.texts().size() > 1) {
            List<String> later = new ArrayList<>();
            for (int i = 1; i < c.texts().size(); i++) {
                Sms s = c.texts().get(i);
                later.add(fields.get(i) + " on day " + (s.day() == null ? "?" : s.day()));
            }
            steps.add("Send the next texts as later broadcasts: " + String.join(", ", later) + ".");
        }
        return steps;
    }

    // ------------------------------------------------------------------ helpers

    static String slotPrefix(boolean es) {
        return es ? "CMO2 SMS ES" : "CMO2 SMS";
    }

    static String startTag(boolean es) {
        return es ? "cmo2-sms-es" : "cmo2-sms";
    }

    private static List<SmsText> texts(SmsContent c, String link) {
        return c.texts().stream().map(s -> new SmsText(s.index(), s.day(), s.text(),
                // Without a link the placeholder is shown as written, not the counting stand-in.
                link == null ? SmsContent.forGhl(s.text()) : SmsContent.forGhl(s.text(), link),
                SmsContent.length(s.text(), link), SmsContent.segments(s.text(), link), SmsContent.plain(s.text(), link))).toList();
    }

    /** The customer's lead capture link for this campaign (with its tracking values), if one is set. */
    private Optional<LeadCaptureService.Link> link(Asset asset, SmsContent c) {
        return capture.link(asset.getTenantId(), asset.getCompanyId(), LeadCaptureService.slug(c.name()));
    }

    /** A successful push into this language's slots, read from its deployment. */
    private record Push(Long assetId, String campaign, Instant pushedAt, int dripDays, int texts, ObjectNode settings) {
        boolean activeAt(Instant now) {
            return pushedAt.plus(Duration.ofDays(dripDays)).isAfter(now);
        }
    }

    /** The newest successful push into the same slots by any SMS campaign of this customer. */
    private Optional<Push> latestPush(Asset asset) {
        String prefix = slotPrefix(spanish(asset));
        Push best = null;
        for (Asset a : assets.findByCompanyIdOrderByCreatedAtDesc(asset.getCompanyId())) {
            if (a.getType() != AssetType.SMS_CAMPAIGN || !Objects.equals(a.getTenantId(), asset.getTenantId())) continue;
            for (AssetDeployment d : deployments.findByAssetIdOrderByCreatedAtDesc(a.getId())) {
                if (d.getStatus() != DeploymentStatus.ACCEPTED || d.getDeployedAt() == null) continue;
                ObjectNode s = settings(d);
                if (s == null || !TARGET.equals(s.path("target").asText()) || !prefix.equals(s.path("slotPrefix").asText())) continue;
                if (best == null || d.getDeployedAt().isAfter(best.pushedAt)) {
                    best = new Push(a.getId(), s.path("campaign").asText("SMS campaign"), d.getDeployedAt(),
                            s.path("dripDays").asInt(1), s.path("texts").asInt(0), s);
                }
                break; // newest first: older pushes of the same draft can't be later
            }
        }
        return Optional.ofNullable(best);
    }

    private SmsSlotHolder holder(Asset asset) {
        Instant now = Instant.now();
        return latestPush(asset).map(p -> new SmsSlotHolder(p.assetId, p.campaign, p.pushedAt, p.dripDays, p.texts,
                p.assetId.equals(asset.getId()), p.activeAt(now))).orElse(null);
    }

    private Optional<AssetDeployment> latest(Long assetId) {
        return deployments.findByAssetIdOrderByCreatedAtDesc(assetId).stream()
                .filter(x -> x.getSettingsJson() != null).findFirst();
    }

    private ObjectNode settings(AssetDeployment d) {
        if (d.getSettingsJson() == null) return null;
        try {
            JsonNode n = json.readTree(d.getSettingsJson());
            return n instanceof ObjectNode o ? o : null;
        } catch (Exception e) {
            return null;
        }
    }

    private Asset sms(Long assetId) {
        Asset a = TenantGuard.owned(assets.findById(assetId)).orElseThrow(() -> ApiException.notFound("Asset not found"));
        if (a.getType() != AssetType.SMS_CAMPAIGN) throw ApiException.badRequest("This isn't an SMS campaign");
        if (a.getStatus() != AssetStatus.APPROVED && a.getStatus() != AssetStatus.DEPLOYED) {
            throw ApiException.conflict("Approve this SMS campaign first (it's " + a.getStatus() + ")");
        }
        return a;
    }

    private SmsContent content(Asset a) {
        return SmsContent.parse(ApprovalService.body(a, json));
    }

    private static boolean spanish(Asset a) {
        return a.getLanguage() == Language.ES;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }

    private static String clip(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
