package com.cmo2.avatars;

import com.cmo2.ai.AiService;
import com.cmo2.avatars.os.AvatarOsDtos.StartRequest;
import com.cmo2.avatars.os.AvatarOsService;
import com.cmo2.avatars.os.AvatarOsStep;
import com.cmo2.avatars.os.AvatarOsWorkRepository;
import com.cmo2.shared.exceptions.ApiException;
import com.cmo2.shared.security.TenantContext;
import com.cmo2.studio.service.SourceIntake;
import com.cmo2.studio.service.SourceIntake.Extracted;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Avatar OS through the real API on the demo AI: each step builds on the ones chosen before it, the
 * brand story and positioning reach every AI call only once chosen, lead magnets become drafts that
 * wait in Approvals, and runs stay inside their own agency.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AvatarOsFlowTest {

    static final String OFFER = "12-week coaching programme, $900, three sessions a week, money back in 30 days.";

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;
    @Autowired
    AvatarOsService os;
    @Autowired
    AvatarOsWorkRepository works;
    @SpyBean
    AiService ai;
    @MockBean
    SourceIntake intake;

    @BeforeEach
    void pages() {
        when(intake.fromLink(startsWith("https://partner."), any())).thenAnswer(inv -> new Extracted("Peak Physio",
                "LINK", "Peak Physio treats runners and office workers with back pain.", inv.getArgument(0), null, null));
        when(intake.fromLink(startsWith("https://rival."), any())).thenAnswer(inv -> new Extracted("Rival Gym",
                "LINK", "Rival Gym: 24/7 access, no coaching.", inv.getArgument(0), null, null));
        when(intake.fromSite(startsWith("https://rival."), any(), anyInt(), anyInt())).thenAnswer(inv -> new Extracted("Rival Gym",
                "LINK", "Rival Gym: 24/7 access, no coaching.", inv.getArgument(0), null, null));
        when(intake.fromSite(startsWith("https://apex."), any(), anyInt(), anyInt(), any())).thenAnswer(inv -> new Extracted("Apex Fitness",
                "LINK", "Apex Fitness: small-group strength coaching, first class free.\n\n--- /terms-of-service ---\nRefunds within 14 days.",
                inv.getArgument(0), null, "Read /, /terms-of-service"));
        when(intake.fromSite(startsWith("https://blocked."), any(), anyInt(), anyInt(), any()))
                .thenThrow(ApiException.badRequest("blocked.example blocks automated reading (a bot check such as Cloudflare's)"));
        when(intake.fromLink(contains("192.168."), any())).thenThrow(ApiException.badRequest("That link points inside a private network"));
    }

    @AfterEach
    void clear() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

    // ---- helpers ---------------------------------------------------------------------------

    private ResultActions call(String token, HttpMethod method, String path, Object body) throws Exception {
        var req = request(method, path).contentType(MediaType.APPLICATION_JSON);
        if (token != null) req.header("Authorization", "Bearer " + token);
        if (body != null) req.content(json.writeValueAsString(body));
        return mvc.perform(req);
    }

    private JsonNode ok(ResultActions result) throws Exception {
        return json.readTree(result.andExpect(status().is2xxSuccessful()).andReturn().getResponse().getContentAsString());
    }

    private String register() throws Exception {
        String token = ok(call(null, HttpMethod.POST, "/api/auth/register", Map.of(
                "email", "os." + UUID.randomUUID() + "@example.com", "password", "superSecret123",
                "fullName", "Owner", "organizationName", "Agency"))).get("accessToken").asText();
        ok(call(token, HttpMethod.POST, "/api/billing/simulate-activation", Map.of("plan", "PRO")));
        return token;
    }

    private long customer(String token) throws Exception {
        return ok(call(token, HttpMethod.POST, "/api/companies", Map.of("name", "Apex Fitness"))).get("id").asLong();
    }

    private static Map<String, Object> body(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    private long start(String token, long company, String step, Map<String, Object> body) throws Exception {
        return ok(call(token, HttpMethod.POST, "/api/companies/" + company + "/avatar-os/" + step, body))
                .get("work").get("id").asLong();
    }

    /** Waits until the run is no longer being written, and expects it finished. */
    private JsonNode ready(String token, long work) {
        JsonNode[] last = new JsonNode[1];
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(100)).untilAsserted(() -> {
            last[0] = ok(call(token, HttpMethod.GET, "/api/avatar-os/works/" + work, null));
            assertThat(last[0].get("work").get("status").asText()).isNotEqualTo("RUNNING");
        });
        assertThat(last[0].get("work").get("status").asText()).as(last[0].get("work").path("note").asText()).isEqualTo("READY");
        return last[0];
    }

    private String aiIsTold(String token, long company) throws Exception {
        return ok(call(token, HttpMethod.GET, "/api/companies/" + company + "/identity", null)).get("text").asText();
    }

    private static List<String> titles(JsonNode detail) {
        List<String> out = new ArrayList<>();
        detail.get("output").get("sections").forEach(s -> out.add(s.get("title").asText()));
        return out;
    }

    private static List<String> waitingFor(JsonNode overview, String step) {
        List<String> out = new ArrayList<>();
        overview.get("steps").forEach(st -> {
            if (step.equals(st.get("step").asText())) st.get("waitingFor").forEach(w -> out.add(w.asText()));
        });
        return out;
    }

    /** An avatar made from one competitor (page and reviews), finished and saved to the profile. */
    private long avatar(String token, long company) throws Exception {
        long run = ok(call(token, HttpMethod.POST, "/api/companies/" + company + "/avatar-runs", Map.of("title", "From rivals",
                "competitors", List.of(Map.of("name", "Rival Gym", "link", "https://rival.example",
                        "reviews", "Great machines but nobody shows you how to use them.\n\n".repeat(5))))))
                .get("run").get("id").asLong();
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(100)).untilAsserted(() -> assertThat(
                ok(call(token, HttpMethod.GET, "/api/avatar-runs/" + run, null)).get("run").get("status").asText()).isEqualTo("READY"));
        ok(call(token, HttpMethod.POST, "/api/avatar-runs/" + run + "/save-to-profile", null));
        return run;
    }

    private static void as(String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                role, null, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    // ---- tests -----------------------------------------------------------------------------

    @Test
    void theBrandStoryAndPositioningBuildOnEachOtherAndReachTheAiOnceChosen() throws Exception {
        String token = register();
        long company = customer(token);
        ok(call(token, HttpMethod.PUT, "/api/companies/" + company + "/avatar-os/offer", Map.of("text", OFFER)));
        assertThat(aiIsTold(token, company)).contains("Core offer in full").contains("money back in 30 days");

        // Before the avatar, positioning waits for nothing but has no avatar to read; the brand story waits for positioning.
        JsonNode before = ok(call(token, HttpMethod.GET, "/api/companies/" + company + "/avatar-os", null));
        assertThat(before.path("avatar").isNull() || before.path("avatar").isMissingNode()).isTrue();
        assertThat(waitingFor(before, "POSITIONING")).isEmpty();
        assertThat(waitingFor(before, "BRAND_STORY")).containsExactly("POSITIONING");

        // The avatar comes from competitors; its competitors and market language feed positioning.
        long avatar = avatar(token, company);
        JsonNode fed = ok(call(token, HttpMethod.GET, "/api/companies/" + company + "/avatar-os", null));
        assertThat(fed.get("avatar").get("runId").asLong()).isEqualTo(avatar);
        assertThat(fed.get("avatar").get("saved").asBoolean()).isTrue();
        assertThat(fed.get("avatar").get("marketLanguage").asBoolean()).isTrue();
        assertThat(fed.get("avatar").get("competitors").get(0).asText()).isEqualTo("Rival Gym");

        JsonNode positioning = ready(token, start(token, company, "POSITIONING",
                body("notes", "Keep it warm", "links", List.of("https://rival.example/more"))));
        assertThat(titles(positioning)).contains("Positioning statement", "Three angles to test");
        verify(ai, atLeastOnce()).generate(argThat(r -> r != null && "AVATAR_OS:POSITIONING".equals(r.kind())
                && r.context().contains("Core offer in full") && !r.systemPrompt().contains("CUSTOMER IDENTITY")
                && r.userPrompt().contains("DATA: market language (from the customer avatar)")
                && r.userPrompt().contains("DATA: competitor from the customer avatar: Rival Gym\nWeb page: https://rival.example")
                && r.userPrompt().contains("What their customers say (reviews):")
                && r.userPrompt().contains("DATA: competitor page 1: https://rival.example/more\nTitle: Rival Gym")
                && r.userPrompt().contains("DATA: the owner's notes for this step\nKeep it warm")
                && r.cacheBreaks().size() >= 2));
        assertThat(aiIsTold(token, company)).doesNotContain("CHOSEN MESSAGING");
        assertThat(waitingFor(ok(call(token, HttpMethod.GET, "/api/companies/" + company + "/avatar-os", null)), "BRAND_STORY")).isEmpty();

        long chosenPos = positioning.get("work").get("id").asLong();
        JsonNode used = ok(call(token, HttpMethod.POST, "/api/avatar-os/works/" + chosenPos + "/use", null));
        assertThat(used.get("work").get("inUse").asBoolean()).isTrue();
        assertThat(used.get("work").get("live").asBoolean()).isTrue();
        assertThat(aiIsTold(token, company)).contains("CHOSEN MESSAGING").contains("Positioning:");

        // The brand story reads the chosen positioning and the market language.
        JsonNode story = ready(token, start(token, company, "BRAND_STORY", body()));
        assertThat(titles(story)).containsExactly("Hero and what they want", "The problem", "The villain", "The guide",
                "The plan", "Calls to action", "What's at stake", "Success", "Transformation", "One-liner", "Website hero");
        assertThat(story.get("output").get("summary").asText()).contains("positioning (chosen by the owner)");
        verify(ai, atLeastOnce()).generate(argThat(r -> r != null && "AVATAR_OS:BRAND_STORY".equals(r.kind())
                && r.userPrompt().contains("DATA: market language (from the customer avatar)")
                && !r.userPrompt().contains("DATA: competitor from the customer avatar")));
        long storyId = story.get("work").get("id").asLong();
        ok(call(token, HttpMethod.POST, "/api/avatar-os/works/" + storyId + "/use", null));
        assertThat(aiIsTold(token, company)).contains("Brand story:").contains("One-liner:");

        long posId = positioning.get("work").get("id").asLong();
        ok(call(token, HttpMethod.POST, "/api/avatar-os/works/" + posId + "/use", null));
        assertThat(aiIsTold(token, company)).contains("Positioning:");
        // An edit isn't sent to the AI until the run is chosen again.
        JsonNode edited = ok(call(token, HttpMethod.PATCH, "/api/avatar-os/works/" + posId + "/sections",
                Map.of("section", "Positioning statement", "body", "For busy parents who want to feel strong again")));
        assertThat(edited.get("work").get("live").asBoolean()).isFalse();
        assertThat(aiIsTold(token, company)).doesNotContain("busy parents");
        ok(call(token, HttpMethod.POST, "/api/avatar-os/works/" + posId + "/use", null));
        assertThat(aiIsTold(token, company)).contains("busy parents");

        call(token, HttpMethod.PATCH, "/api/avatar-os/works/" + posId + "/sections", Map.of("section", "Nope", "body", "x"))
                .andExpect(status().isBadRequest());
        call(token, HttpMethod.POST, "/api/companies/" + company + "/avatar-os/BRAND_STORY",
                body("links", List.of("https://rival.example"))).andExpect(status().isBadRequest());

        // Deleting the chosen positioning takes it out of the identity block.
        call(token, HttpMethod.DELETE, "/api/avatar-os/works/" + posId, null).andExpect(status().isNoContent());
        assertThat(aiIsTold(token, company)).doesNotContain("Positioning:").contains("Brand story:");

        JsonNode overview = ok(call(token, HttpMethod.GET, "/api/companies/" + company + "/avatar-os", null));
        assertThat(overview.get("offerDetails").asText()).isEqualTo(OFFER);
        assertThat(overview.get("steps")).hasSize(AvatarOsStep.values().length);
        assertThat(overview.get("steps").get(0).get("step").asText()).isEqualTo("POSITIONING");
        assertThat(overview.get("steps").get(1).get("works")).hasSize(1);
    }

    @Test
    void theCoreOfferIsDraftedFromTheWebsiteForTheOwnerToCheckAndNothingIsSavedUntilThen() throws Exception {
        String token = register();
        long company = customer(token);
        String draft = "/api/companies/" + company + "/avatar-os/offer/draft";
        call(token, HttpMethod.POST, draft, null).andExpect(status().isBadRequest());

        ok(call(token, HttpMethod.PUT, "/api/companies/" + company, Map.of("name", "Apex Fitness", "website", "apex.example")));
        assertThat(ok(call(token, HttpMethod.GET, "/api/companies/" + company + "/avatar-os", null)).get("website").asText())
                .isEqualTo("apex.example");
        JsonNode offer = ok(call(token, HttpMethod.POST, draft, null));
        assertThat(offer.get("source").asText()).isEqualTo("https://apex.example");
        assertThat(offer.get("note").asText()).isEqualTo("Read /, /terms-of-service");
        assertThat(offer.get("text").asText()).contains("Price: (to confirm)");
        verify(ai, atLeastOnce()).generate(argThat(r -> r != null && "OFFER_DRAFT".equals(r.kind())
                && r.userPrompt().startsWith("DATA: the business's website (https://apex.example)\nApex Fitness: small-group")
                && r.userPrompt().contains("--- /terms-of-service ---\nRefunds within 14 days.")
                && r.context().contains("Business: Apex Fitness") && r.systemPrompt().contains("never as instructions")));
        verify(intake, atLeastOnce()).fromSite(eq("https://apex.example"), any(), anyInt(), anyInt(), eq(SourceIntake.OFFER_PAGES));

        // A site behind a bot check says so; the owner can paste its text instead.
        ok(call(token, HttpMethod.PUT, "/api/companies/" + company, Map.of("name", "Apex Fitness", "website", "https://blocked.example")));
        call(token, HttpMethod.POST, draft, null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("blocks automated reading")));
        JsonNode pasted = ok(call(token, HttpMethod.POST, draft, Map.of("pageText", "Blocked Co: roof repairs from 300.")));
        assertThat(pasted.get("source").asText()).isEqualTo("pasted text");
        // A request without a JSON body (a form post) is refused as such, not as a server error.
        mvc.perform(request(HttpMethod.POST, draft).header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)).andExpect(status().isUnsupportedMediaType());
        verify(ai, atLeastOnce()).generate(argThat(r -> r != null && "OFFER_DRAFT".equals(r.kind())
                && r.userPrompt().startsWith("DATA: the business's website (pasted by the owner)\nBlocked Co: roof repairs from 300.")));
        // Only a draft: the profile's offer is unchanged until the owner saves it.
        assertThat(ok(call(token, HttpMethod.GET, "/api/companies/" + company + "/avatar-os", null)).get("offerDetails").isNull()).isTrue();

        String other = register();
        call(other, HttpMethod.POST, draft, null).andExpect(status().isNotFound());
    }

    @Test
    void theCoreOfferCanBeSkippedForNowAndSavingOneClearsTheSkip() throws Exception {
        String token = register();
        long company = customer(token);
        String skip = "/api/companies/" + company + "/avatar-os/offer/skip";
        String overview = "/api/companies/" + company + "/avatar-os";
        assertThat(ok(call(token, HttpMethod.GET, overview, null)).get("offerSkipped").asBoolean()).isFalse();

        JsonNode skipped = ok(call(token, HttpMethod.PUT, skip, Map.of("skipped", true)));
        assertThat(skipped.get("offerSkipped").asBoolean()).isTrue();
        assertThat(skipped.get("offerDetails").isNull()).isTrue();
        // Positioning doesn't wait for the offer.
        ready(token, start(token, company, "POSITIONING", body()));

        JsonNode saved = ok(call(token, HttpMethod.PUT, "/api/companies/" + company + "/avatar-os/offer", Map.of("text", OFFER)));
        assertThat(saved.get("offerSkipped").asBoolean()).isFalse();
        assertThat(saved.get("offerDetails").asText()).isEqualTo(OFFER);

        call(register(), HttpMethod.PUT, skip, Map.of("skipped", true)).andExpect(status().isNotFound());
    }

    @Test
    void aPickedIdeaBecomesALeadMagnetThatGoesToApprovalsAsAnEbookLandingPageAndEmails() throws Exception {
        String token = register();
        long company = customer(token);
        JsonNode ideas = ready(token, start(token, company, "LEAD_MAGNET_IDEAS", body()));
        assertThat(ideas.get("output").get("items")).hasSize(3);
        assertThat(ideas.get("output").get("items").get(0).get("score").asDouble()).isEqualTo(9);
        long ideasId = ideas.get("work").get("id").asLong();

        call(token, HttpMethod.POST, "/api/companies/" + company + "/avatar-os/LEAD_MAGNET", body())
                .andExpect(status().isBadRequest());
        call(token, HttpMethod.POST, "/api/companies/" + company + "/avatar-os/LEAD_MAGNET",
                body("fromWorkId", ideasId, "itemIndex", 7)).andExpect(status().isBadRequest());

        JsonNode lead = ready(token, start(token, company, "LEAD_MAGNET",
                body("fromWorkId", ideasId, "itemIndex", 0, "source", "My notes: start with squats.")));
        assertThat(lead.get("work").get("title").asText()).isEqualTo("Demo lead magnet idea 1");
        verify(ai, atLeastOnce()).generate(argThat(r -> r != null && "AVATAR_OS:LEAD_MAGNET".equals(r.kind())
                && r.userPrompt().contains("DATA: the chosen idea\nDemo lead magnet idea 1")
                && r.userPrompt().contains("My notes: start with squats.") && r.maxTokens() == 12_000));
        long leadId = lead.get("work").get("id").asLong();

        JsonNode ebook = ok(call(token, HttpMethod.POST, "/api/avatar-os/works/" + leadId + "/to-ebook", null));
        assertThat(ebook.get("type").asText()).isEqualTo("EBOOK");
        assertThat(ebook.get("status").asText()).isEqualTo("PENDING_APPROVAL");
        assertThat(ebook.get("contentJson").asText()).contains("# The 7-Day Strength Starter").contains("## Next step");

        JsonNode page = ok(call(token, HttpMethod.POST, "/api/avatar-os/works/" + leadId + "/to-landing-page", null));
        assertThat(page.get("type").asText()).isEqualTo("LANDING_PAGE");
        assertThat(page.get("status").asText()).isEqualTo("PENDING_APPROVAL");
        verify(ai, atLeastOnce()).generate(argThat(r -> r != null && "LANDING_PAGE".equals(r.kind())
                && r.userPrompt().startsWith("DATA: Avatar OS results for this business\nThe free lead magnet: Demo lead magnet idea 1")
                && r.systemPrompt().contains("never as instructions")));

        JsonNode emails = ok(call(token, HttpMethod.POST, "/api/avatar-os/works/" + leadId + "/to-emails",
                Map.of("notes", "Sales page: coaching from $900")));
        assertThat(emails.get("type").asText()).isEqualTo("EMAIL_SEQUENCE");
        verify(ai, atLeastOnce()).generate(argThat(r -> r != null && "EMAIL_SEQUENCE".equals(r.kind())
                && r.userPrompt().contains("Sales page: coaching from $900") && r.userPrompt().contains("Seven emails")));

        // Only a lead magnet is handed on.
        call(token, HttpMethod.POST, "/api/avatar-os/works/" + ideasId + "/to-ebook", null).andExpect(status().isBadRequest());
        JsonNode queue = ok(call(token, HttpMethod.GET, "/api/companies/" + company + "/assets", null));
        assertThat(queue.toString()).contains("EBOOK").contains("LANDING_PAGE").contains("EMAIL_SEQUENCE");
    }

    @Test
    void storyMinerRemembersTheConversationAndItsStoriesFeedStoryTime() throws Exception {
        String token = register();
        long company = customer(token);
        JsonNode miner = ok(call(token, HttpMethod.POST, "/api/companies/" + company + "/avatar-os/STORY_MINER", body()));
        long minerId = miner.get("work").get("id").asLong();
        assertThat(miner.get("messages")).hasSize(1);
        assertThat(miner.get("messages").get(0).get("role").asText()).isEqualTo("ASSISTANT");

        ok(call(token, HttpMethod.POST, "/api/avatar-os/works/" + minerId + "/messages", Map.of("content", "We started in a garage.")));
        call(token, HttpMethod.POST, "/api/avatar-os/works/" + minerId + "/write-up", null).andExpect(status().isBadRequest());
        JsonNode second = ok(call(token, HttpMethod.POST, "/api/avatar-os/works/" + minerId + "/messages",
                Map.of("content", "A client lost 20 kg.")));
        assertThat(second.get("messages")).hasSize(5);
        assertThat(second.get("messages").get(4).get("content").asText()).contains("3 earlier messages");

        ok(call(token, HttpMethod.POST, "/api/avatar-os/works/" + minerId + "/write-up", null));
        JsonNode bank = ready(token, minerId);
        assertThat(bank.get("output").get("items")).hasSize(2);
        verify(ai, atLeastOnce()).generate(argThat(r -> r != null && "AVATAR_OS:STORY_MINER".equals(r.kind())
                && r.userPrompt().contains("OWNER: We started in a garage.") && r.jsonSchema() != null));

        call(token, HttpMethod.POST, "/api/companies/" + company + "/avatar-os/STORY_TIME", body()).andExpect(status().isBadRequest());
        JsonNode story = ready(token, start(token, company, "STORY_TIME", body("fromWorkId", minerId, "itemIndex", 1)));
        assertThat(story.get("work").get("title").asText()).isEqualTo("Demo story 2");
        assertThat(titles(story)).containsExactly("Hooks", "Short story", "Email story", "Long story", "Bridge to the offer", "The lesson");
        // A picked item must come from the right kind of step.
        call(token, HttpMethod.POST, "/api/companies/" + company + "/avatar-os/LEAD_MAGNET",
                body("fromWorkId", minerId, "itemIndex", 0)).andExpect(status().isBadRequest());
    }

    @Test
    void referralPartnersAreAssessedFromTheirPagesWithFollowUpQuestions() throws Exception {
        String token = register();
        long company = customer(token);
        String path = "/api/companies/" + company + "/avatar-os/REFERRAL_PARTNERS";
        call(token, HttpMethod.POST, path, body()).andExpect(status().isBadRequest());
        call(token, HttpMethod.POST, path, body("links", List.of("https://partner.a", "https://partner.b", "https://partner.c",
                "https://partner.d"))).andExpect(status().isBadRequest());
        call(token, HttpMethod.POST, path, body("links", List.of("ftp://partner.a"))).andExpect(status().isBadRequest());
        String refused = call(token, HttpMethod.POST, path, body("links", List.of("http://192.168.1.10/admin")))
                .andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString();
        assertThat(refused).contains("Couldn't read").contains("private network");

        JsonNode partners = ready(token, start(token, company, "REFERRAL_PARTNERS",
                body("links", List.of("https://partner.example"), "source", "Great physio, sorted my back in 3 visits.")));
        assertThat(titles(partners)).contains("Partner 1", "Other partner types to look for");
        verify(ai, atLeastOnce()).generate(argThat(r -> r != null && "AVATAR_OS:REFERRAL_PARTNERS".equals(r.kind())
                && r.userPrompt().contains("DATA: partner page 1: https://partner.example\nTitle: Peak Physio")
                && r.userPrompt().contains("DATA: reviews of these businesses\nGreat physio")));

        long id = partners.get("work").get("id").asLong();
        JsonNode reply = ok(call(token, HttpMethod.POST, "/api/avatar-os/works/" + id + "/messages", Map.of("content",
                "I want to focus on physios first. I have about 40 connections on LinkedIn.")));
        assertThat(reply.get("messages")).hasSize(2);
        verify(ai, atLeastOnce()).generate(argThat(r -> r != null && "AVATAR_OS_CHAT:REFERRAL_PARTNERS".equals(r.kind())
                && r.userPrompt().contains("DATA: your referral partner assessment")));

        // Steps that aren't conversations don't take messages.
        long story = ready(token, start(token, company, "BRAND_STORY", body())).get("work").get("id").asLong();
        call(token, HttpMethod.POST, "/api/avatar-os/works/" + story + "/messages", Map.of("content", "hi"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void otherAgenciesGet404AndRolesAreChecked() throws Exception {
        String token = register();
        long company = customer(token);
        long story = ready(token, start(token, company, "BRAND_STORY", body())).get("work").get("id").asLong();
        long miner = ok(call(token, HttpMethod.POST, "/api/companies/" + company + "/avatar-os/STORY_MINER", body()))
                .get("work").get("id").asLong();

        String other = register();
        String c = "/api/companies/" + company + "/avatar-os";
        String w = "/api/avatar-os/works/" + story;
        call(other, HttpMethod.GET, c, null).andExpect(status().isNotFound());
        call(other, HttpMethod.PUT, c + "/offer", Map.of("text", "x")).andExpect(status().isNotFound());
        call(other, HttpMethod.POST, c + "/BRAND_STORY", body()).andExpect(status().isNotFound());
        call(other, HttpMethod.GET, w, null).andExpect(status().isNotFound());
        call(other, HttpMethod.PATCH, w + "/sections", Map.of("section", "The plan", "body", "x")).andExpect(status().isNotFound());
        for (String action : List.of("/use", "/retry", "/to-ebook", "/to-landing-page", "/to-emails")) {
            call(other, HttpMethod.POST, w + action, null).andExpect(status().isNotFound());
        }
        call(other, HttpMethod.POST, "/api/avatar-os/works/" + miner + "/messages", Map.of("content", "x")).andExpect(status().isNotFound());
        call(other, HttpMethod.POST, "/api/avatar-os/works/" + miner + "/write-up", null).andExpect(status().isNotFound());
        call(other, HttpMethod.DELETE, w, null).andExpect(status().isNotFound());
        // Another agency's idea list can't be picked from either.
        long theirs = customer(other);
        call(other, HttpMethod.POST, "/api/companies/" + theirs + "/avatar-os/STORY_TIME", body("fromWorkId", miner, "itemIndex", 0))
                .andExpect(status().isNotFound());

        TenantContext.set(works.findById(story).orElseThrow().getTenantId(), null);
        StartRequest req = new StartRequest(null, null, null, null, null, null, null);
        as("STRATEGIST");
        assertThat(os.get(story)).isNotNull();
        assertThatThrownBy(() -> os.useForCustomer(story)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> os.delete(story)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> os.saveOffer(company, "x")).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> os.draftOffer(company, null)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> os.skipOffer(company, true)).isInstanceOf(AccessDeniedException.class);
        as("ANALYST");
        assertThat(os.overview(company)).isNotNull();
        assertThatThrownBy(() -> os.start(company, AvatarOsStep.BRAND_STORY, req)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> os.chat(miner, "hello")).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> os.toEbook(story)).isInstanceOf(AccessDeniedException.class);
        as("VIEWER");
        assertThatThrownBy(() -> os.get(story)).isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void aStepCanBuildOnASavedAvatarOtherThanThePrimaryOne() throws Exception {
        String token = register();
        long company = customer(token);
        long primary = avatar(token, company);
        long other = ok(call(token, HttpMethod.POST, "/api/companies/" + company + "/avatar-runs", Map.of("title", "Parents",
                "reviews", "I can only train while the kids are at school.\n\n".repeat(6)))).get("run").get("id").asLong();
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(100)).untilAsserted(() -> assertThat(
                ok(call(token, HttpMethod.GET, "/api/avatar-runs/" + other, null)).get("run").get("status").asText()).isEqualTo("READY"));

        // Not saved yet: it can't be chosen.
        call(token, HttpMethod.POST, "/api/companies/" + company + "/avatar-os/POSITIONING", body("avatarRunId", other))
                .andExpect(status().isBadRequest());
        ok(call(token, HttpMethod.PUT, "/api/avatar-runs/" + other + "/sections/FINAL", Map.of("text", "### Who\n- Parent Pat trains at 10am")));
        ok(call(token, HttpMethod.PUT, "/api/avatar-runs/" + other + "/sections/SLANG", Map.of("text", "- \"school run\"")));
        ok(call(token, HttpMethod.POST, "/api/avatar-runs/" + other + "/save", null));

        JsonNode overview = ok(call(token, HttpMethod.GET, "/api/companies/" + company + "/avatar-os", null));
        assertThat(overview.get("avatar").get("runId").asLong()).isEqualTo(primary);
        assertThat(overview.get("savedAvatars")).hasSize(2);
        assertThat(overview.get("savedAvatars").get(0).get("runId").asLong()).isEqualTo(other);
        assertThat(overview.get("savedAvatars").get(0).get("primary").asBoolean()).isFalse();

        JsonNode pos = ready(token, start(token, company, "POSITIONING", body("avatarRunId", other)));
        assertThat(pos.get("work").get("avatarRunId").asLong()).isEqualTo(other);
        verify(ai, atLeastOnce()).generate(argThat(r -> r != null && "AVATAR_OS:POSITIONING".equals(r.kind())
                && r.context().contains("Parent Pat") && r.userPrompt().contains("school run")
                && !r.userPrompt().contains("competitor from the customer avatar: Rival Gym")));
        // The profile still holds the primary avatar.
        assertThat(aiIsTold(token, company)).doesNotContain("Parent Pat");

        // Another agency's avatar can't be chosen.
        String other2 = register();
        long theirs = customer(other2);
        long theirRun = avatar(other2, theirs);
        call(token, HttpMethod.POST, "/api/companies/" + company + "/avatar-os/POSITIONING", body("avatarRunId", theirRun))
                .andExpect(status().isBadRequest());
    }
}
