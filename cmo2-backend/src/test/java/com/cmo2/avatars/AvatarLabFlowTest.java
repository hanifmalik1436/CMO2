package com.cmo2.avatars;

import com.cmo2.ai.AiMessages.AiRequest;
import com.cmo2.ai.AiMessages.AiResult;
import com.cmo2.ai.AiService;
import com.cmo2.avatars.domain.AvatarRun;
import com.cmo2.avatars.dto.AvatarDtos;
import com.cmo2.avatars.repository.AvatarRunRepository;
import com.cmo2.avatars.service.AvatarLabService;
import com.cmo2.avatars.service.AvatarRunner;
import com.cmo2.shared.exceptions.ApiException;
import com.cmo2.shared.security.TenantContext;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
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
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The Avatar Lab through the real API on the demo AI: reviews become four sections, nothing reaches
 * the customer's AI calls until an attempt is saved, and attempts stay inside their own agency.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AvatarLabFlowTest {

    static final String REVIEWS = "They called me back the same day, which nobody else did.\n\n".repeat(6);

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;
    @Autowired
    AvatarLabService lab;
    @Autowired
    AvatarRunner runner;
    @Autowired
    AvatarRunRepository runs;
    @SpyBean
    AiService ai;
    @MockBean
    com.cmo2.studio.service.SourceIntake intake;
    @MockBean
    com.cmo2.shared.notify.TeamNotifier team;

    @AfterEach
    void clear() {
        TenantContext.clear();
        SecurityContextHolder.clearContext();
    }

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
                "email", "avatar." + UUID.randomUUID() + "@example.com", "password", "superSecret123",
                "fullName", "Owner", "organizationName", "Agency"))).get("accessToken").asText();
        ok(call(token, HttpMethod.POST, "/api/billing/simulate-activation", Map.of("plan", "PRO")));
        return token;
    }

    private long customer(String token) throws Exception {
        return customer(token, "Northwind Solar");
    }

    private long customer(String token, String name) throws Exception {
        return ok(call(token, HttpMethod.POST, "/api/companies", Map.of("name", name))).get("id").asLong();
    }

    private long start(String token, long company) throws Exception {
        return ok(call(token, HttpMethod.POST, "/api/companies/" + company + "/avatar-runs",
                Map.of("title", "Homeowners", "reviews", REVIEWS))).get("run").get("id").asLong();
    }

    /** Waits until the attempt is no longer being written. */
    private JsonNode settled(String token, long run) {
        JsonNode[] last = new JsonNode[1];
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(100)).untilAsserted(() -> {
            last[0] = ok(call(token, HttpMethod.GET, "/api/avatar-runs/" + run, null));
            assertThat(last[0].get("run").get("status").asText()).isNotEqualTo("RUNNING");
        });
        return last[0];
    }

    private String aiIsTold(String token, long company) throws Exception {
        return ok(call(token, HttpMethod.GET, "/api/companies/" + company + "/identity", null)).get("text").asText();
    }

    @Test
    void reviewsBecomeAnAvatarThatReachesTheAiOnlyOnceSaved() throws Exception {
        String token = register();
        long company = customer(token);
        long run = start(token, company);
        JsonNode done = settled(token, run);

        assertThat(done.get("run").get("status").asText()).isEqualTo("READY");
        assertThat(done.get("sections")).hasSize(14);
        assertThat(done.get("run").get("live").asBoolean()).isFalse();
        assertThat(aiIsTold(token, company)).doesNotContain("CUSTOMER AVATAR");

        // The sample is written from this attempt, though it isn't saved, and never becomes an asset.
        assertThat(ok(call(token, HttpMethod.POST, "/api/avatar-runs/" + run + "/sample-post", null))
                .get("samplePost").asText()).isNotBlank();
        verify(ai, atLeastOnce()).generate(argThat(r -> r != null && "SOCIAL_MEDIA".equals(r.kind())
                && r.context().contains("CUSTOMER AVATAR")));
        assertThat(ok(call(token, HttpMethod.GET, "/api/companies/" + company + "/assets", null))).isEmpty();

        // The profile gets the final avatar, written from the 13 steps, not the steps themselves.
        assertThat(done.get("profileText").asText()).isEqualTo(done.get("sections").get("FINAL").asText()).contains("Careful Chris");
        ok(call(token, HttpMethod.PUT, "/api/avatar-runs/" + run + "/sections/FINAL", Map.of("text", "Edited pain: the final avatar")));
        assertThat(ok(call(token, HttpMethod.POST, "/api/avatar-runs/" + run + "/save-to-profile", null))
                .get("run").get("live").asBoolean()).isTrue();
        assertThat(aiIsTold(token, company)).contains("CUSTOMER AVATAR").contains("Edited pain: the final avatar")
                .doesNotContain("Relevant phrases");

        // The profile form doesn't send the avatar, and must not clear it.
        ok(call(token, HttpMethod.PUT, "/api/companies/" + company + "/profile",
                Map.of("name", "Northwind Solar", "offer", "Panels")));
        assertThat(aiIsTold(token, company)).contains("Edited pain").contains("Panels");

        // A new attempt isn't shown the saved avatar.
        reset(ai);
        settled(token, start(token, company));
        ArgumentCaptor<AiRequest> asked = ArgumentCaptor.forClass(AiRequest.class);
        verify(ai, atLeastOnce()).generate(asked.capture());
        assertThat(asked.getAllValues()).allSatisfy(r -> assertThat(r.fullSystemPrompt()).doesNotContain("Edited pain"));

        ok(call(token, HttpMethod.PUT, "/api/companies/" + company + "/profile/avatar", Map.of("content", " ")));
        assertThat(aiIsTold(token, company)).doesNotContain("CUSTOMER AVATAR");
    }

    @Test
    void aTooLongSectionIsShortenedSoTheAvatarFitsTheProfile() throws Exception {
        String token = register();
        long company = customer(token);
        String longSection = "- **Finding:** they want a clear price and a call back the same day.\n".repeat(150);
        assertThat(longSection.length()).isGreaterThan(AvatarRunner.SECTION_MAX);
        doReturn(new AiResult(longSection, 0, 0, "test")).when(ai).generate(argThat(r -> r != null && "AVATAR:AVATAR".equals(r.kind())));

        long run = start(token, company);
        JsonNode done = settled(token, run);
        assertThat(done.get("run").get("status").asText()).isEqualTo("READY");
        assertThat(done.get("sections").get("AVATAR").asText().length()).isLessThanOrEqualTo(AvatarRunner.SECTION_MAX);
        verify(ai).generate(argThat(r -> r != null && r.kind().startsWith("AVATAR_SHORTEN:")));
        ok(call(token, HttpMethod.POST, "/api/avatar-runs/" + run + "/save-to-profile", null));

        // The profile holds 25,000 characters.
        String profile = "/api/companies/" + company + "/profile/avatar";
        ok(call(token, HttpMethod.PUT, profile, Map.of("content", "a".repeat(25_000))));
        call(token, HttpMethod.PUT, profile, Map.of("content", "a".repeat(25_001))).andExpect(status().isBadRequest());
    }

    @Test
    void cuttingKeepsWholeLines() {
        assertThat(AvatarRunner.cut("short", 10)).isEqualTo("short");
        String text = "first line\nsecond line\nthird line";
        assertThat(AvatarRunner.cut(text, 25)).isEqualTo("first line\nsecond line");
        assertThat(AvatarRunner.cut("x".repeat(30), 10)).hasSize(10);
    }

    @Test
    void aFailedAttemptContinuesWhereItStoppedAndRunningAgainKeepsTheOriginal() throws Exception {
        String token = register();
        long company = customer(token);
        doThrow(ApiException.conflict("AI is busy")).when(ai).generate(argThat(r -> r != null && "AVATAR:PAINS".equals(r.kind())));
        long run = start(token, company);
        JsonNode failed = settled(token, run);
        assertThat(failed.get("run").get("status").asText()).isEqualTo("FAILED");
        assertThat(failed.get("run").get("currentStep").asText()).isEqualTo("PAINS");
        assertThat(failed.get("note").asText()).isEqualTo("AI is busy");
        assertThat(failed.get("sections")).hasSize(2);
        call(token, HttpMethod.POST, "/api/avatar-runs/" + run + "/save-to-profile", null).andExpect(status().isBadRequest());

        reset(ai);
        ok(call(token, HttpMethod.PUT, "/api/avatar-runs/" + run + "/sections/AVATAR", Map.of("text", "My own avatar")));
        ok(call(token, HttpMethod.POST, "/api/avatar-runs/" + run + "/continue", null));
        JsonNode done = settled(token, run);
        assertThat(done.get("sections")).hasSize(14);
        assertThat(done.get("sections").get("AVATAR").asText()).isEqualTo("My own avatar");
        call(token, HttpMethod.POST, "/api/avatar-runs/" + run + "/continue", null).andExpect(status().isConflict());

        ok(call(token, HttpMethod.PUT, "/api/avatar-runs/" + run + "/sections/DAY", Map.of("text", "My own day")));
        long again = ok(call(token, HttpMethod.POST, "/api/avatar-runs/" + run + "/rerun?from=MARKET", null))
                .get("run").get("id").asLong();
        JsonNode second = settled(token, again);
        assertThat(second.get("sections").get("AVATAR").asText()).isEqualTo("My own avatar");
        assertThat(second.get("sections").get("DAY").asText()).isNotEqualTo("My own day");
        assertThat(settled(token, run).get("sections").get("DAY").asText()).isEqualTo("My own day");
        assertThat(ok(call(token, HttpMethod.GET, "/api/companies/" + company + "/avatar-runs", null))).hasSize(2);
    }

    @Test
    void aRunningAttemptIsLockedAndARestartLetsItContinue() throws Exception {
        String token = register();
        long company = customer(token);
        long id = start(token, company);
        settled(token, id);
        // As a crash would leave it: marked running, with nothing writing it.
        AvatarRun run = runs.findById(id).orElseThrow();
        run.setStatus(AvatarRun.RUNNING);
        run.setDayText(null);
        run.setStartedAt(Instant.now().minus(Duration.ofDays(1)));
        runs.save(run);

        call(token, HttpMethod.PUT, "/api/avatar-runs/" + id + "/sections/AVATAR", Map.of("text", "x")).andExpect(status().isConflict());
        call(token, HttpMethod.DELETE, "/api/avatar-runs/" + id, null).andExpect(status().isConflict());
        call(token, HttpMethod.POST, "/api/companies/" + company + "/avatar-runs", Map.of("title", "Second", "reviews", REVIEWS))
                .andExpect(status().isConflict());

        runner.failInterrupted();
        assertThat(settled(token, id).get("note").asText()).contains("restarted");
        ok(call(token, HttpMethod.POST, "/api/avatar-runs/" + id + "/continue", null));
        assertThat(settled(token, id).get("run").get("status").asText()).isEqualTo("READY");
        call(token, HttpMethod.DELETE, "/api/avatar-runs/" + id, null).andExpect(status().isNoContent());
        call(token, HttpMethod.GET, "/api/avatar-runs/" + id, null).andExpect(status().isNotFound());
    }

    @Test
    void anotherAgencyGetsNotFoundEverywhere() throws Exception {
        String ownerA = register();
        long company = customer(ownerA);
        long run = start(ownerA, company);
        settled(ownerA, run);
        String ownerB = register();

        String c = "/api/companies/" + company;
        String r = "/api/avatar-runs/" + run;
        call(ownerB, HttpMethod.GET, c + "/avatar-runs", null).andExpect(status().isNotFound());
        call(ownerB, HttpMethod.POST, c + "/avatar-runs", Map.of("title", "x", "reviews", REVIEWS)).andExpect(status().isNotFound());
        call(ownerB, HttpMethod.PUT, c + "/profile/avatar", Map.of("content", "x")).andExpect(status().isNotFound());
        call(ownerB, HttpMethod.GET, r, null).andExpect(status().isNotFound());
        call(ownerB, HttpMethod.PUT, r + "/sections/AVATAR", Map.of("text", "x")).andExpect(status().isNotFound());
        for (String action : List.of("/rerun?from=AVATAR", "/continue", "/sample-post", "/save-to-profile", "/save",
                "/primary", "/rewrite-final", "/to-notion")) {
            call(ownerB, HttpMethod.POST, r + action, null).andExpect(status().isNotFound());
        }
        call(ownerB, HttpMethod.DELETE, r + "/save", null).andExpect(status().isNotFound());
        call(ownerB, HttpMethod.DELETE, r, null).andExpect(status().isNotFound());
    }

    @Test
    void aStrategistCanExperimentButNotSaveToTheProfile() throws Exception {
        String token = register();
        long run = start(token, customer(token));
        settled(token, run);
        TenantContext.set(runs.findById(run).orElseThrow().getTenantId(), null);

        as("STRATEGIST");
        assertThat(lab.samplePost(run).samplePost()).isNotBlank();
        assertThatThrownBy(() -> lab.saveToProfile(run)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> lab.save(run, false)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> lab.makePrimary(run)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> lab.unsave(run)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> lab.toNotion(run)).isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> lab.delete(run)).isInstanceOf(AccessDeniedException.class);
        as("ANALYST");
        assertThatThrownBy(() -> lab.rewriteFinal(run)).isInstanceOf(AccessDeniedException.class);
        assertThat(lab.get(run)).isNotNull();
        assertThatThrownBy(() -> lab.samplePost(run)).isInstanceOf(AccessDeniedException.class);
        as("VIEWER");
        assertThatThrownBy(() -> lab.get(run)).isInstanceOf(AccessDeniedException.class);
    }

    private long ready(String token, long company, String title) throws Exception {
        long id = ok(call(token, HttpMethod.POST, "/api/companies/" + company + "/avatar-runs",
                Map.of("title", title, "reviews", REVIEWS))).get("run").get("id").asLong();
        settled(token, id);
        return id;
    }

    private ResultActions combine(String token, long company, Object... runIds) throws Exception {
        return call(token, HttpMethod.POST, "/api/companies/" + company + "/avatar-runs/combine",
                Map.of("title", "Master", "runIds", List.of(runIds)));
    }

    @Test
    void severalAttemptsCombineIntoAMasterAvatarThatCanBeSaved() throws Exception {
        String token = register();
        long company = customer(token);
        long own = ready(token, company, "Own reviews");
        long rival = ready(token, company, "Competitor A");
        ok(call(token, HttpMethod.PUT, "/api/avatar-runs/" + rival + "/sections/PAINS", Map.of("text", "Rival pain")));

        reset(ai);
        long master = ok(combine(token, company, own, rival)).get("run").get("id").asLong();
        JsonNode done = settled(token, master);
        assertThat(done.get("run").get("status").asText()).isEqualTo("READY");
        assertThat(done.get("run").get("sourceCount").asInt()).isEqualTo(2);
        assertThat(done.get("sections")).hasSize(14);
        assertThat(done.get("reviews").isNull()).isTrue();
        assertThat(done.get("sources").findValuesAsText("title")).containsExactly("Own reviews", "Competitor A");
        assertThat(done.get("sections").get("PAINS").asText()).contains("2 of 2 sources");

        // Each section is merged from both sources' version of it.
        ArgumentCaptor<AiRequest> asked = ArgumentCaptor.forClass(AiRequest.class);
        verify(ai, atLeastOnce()).generate(asked.capture());
        AiRequest pains = asked.getAllValues().stream().filter(r -> "AVATAR_MASTER:PAINS".equals(r.kind())).findFirst().orElseThrow();
        assertThat(pains.userPrompt()).contains("DATA: Source 1 \"Own reviews\"").contains("DATA: Source 2 \"Competitor A\"")
                .contains("Rival pain").contains("DATA: master what the market is thinking (already written)");
        // Every research step is merged; the final avatar is then written from the merged steps.
        assertThat(asked.getAllValues()).noneMatch(r -> r.kind().startsWith("AVATAR:") && !"AVATAR:FINAL".equals(r.kind()));
        AiRequest last = asked.getAllValues().stream().filter(r -> "AVATAR:FINAL".equals(r.kind())).findFirst().orElseThrow();
        assertThat(last.userPrompt()).doesNotContain("DATA: reviews and comments").contains("DATA: Pains and desires (already written)")
                .contains("DATA: Relevant phrases (already written)");

        assertThat(ok(call(token, HttpMethod.POST, "/api/avatar-runs/" + master + "/save-to-profile", null))
                .get("run").get("live").asBoolean()).isTrue();
        assertThat(aiIsTold(token, company)).contains("CUSTOMER AVATAR").contains("Careful Chris");
        JsonNode list = ok(call(token, HttpMethod.GET, "/api/companies/" + company + "/avatar-runs", null));
        assertThat(list.get(0).get("sourceCount").asInt()).isEqualTo(2);
        assertThat(list.get(1).get("sourceCount").asInt()).isZero();
    }

    @Test
    void aMasterAvatarKeepsItsOwnCopyOfItsSources() throws Exception {
        String token = register();
        long company = customer(token);
        long a = ready(token, company, "A");
        long b = ready(token, company, "B");
        long master = ok(combine(token, company, a, b)).get("run").get("id").asLong();
        settled(token, master);

        // Deleting a source leaves the master, its continue and its run-again working.
        call(token, HttpMethod.DELETE, "/api/avatar-runs/" + b, null).andExpect(status().isNoContent());
        AvatarRun run = runs.findById(master).orElseThrow();
        run.setStatus(AvatarRun.FAILED);
        run.setDayText(null);
        runs.save(run);
        ok(call(token, HttpMethod.POST, "/api/avatar-runs/" + master + "/continue", null));
        JsonNode resumed = settled(token, master);
        assertThat(resumed.get("run").get("status").asText()).isEqualTo("READY");
        assertThat(resumed.get("sources").findValuesAsText("title")).containsExactly("A", "B");

        long again = ok(call(token, HttpMethod.POST, "/api/avatar-runs/" + master + "/rerun?from=PAINS", null))
                .get("run").get("id").asLong();
        JsonNode second = settled(token, again);
        assertThat(second.get("run").get("status").asText()).isEqualTo("READY");
        assertThat(second.get("run").get("sourceCount").asInt()).isEqualTo(2);
        assertThat(second.get("sections").get("PAINS").asText()).contains("2 of 2 sources");
    }

    @Test
    void combiningNeedsTwoToFiveFinishedAttemptsOfTheSameCustomer() throws Exception {
        String token = register();
        long company = customer(token);
        long a = ready(token, company, "A");
        long b = ready(token, company, "B");

        combine(token, company, a).andExpect(status().isBadRequest());
        combine(token, company, a, b, a + 100, a + 101, a + 102, a + 103).andExpect(status().isBadRequest());
        combine(token, company, a, a).andExpect(status().isBadRequest());

        AvatarRun stopped = runs.findById(b).orElseThrow();
        stopped.setStatus(AvatarRun.FAILED);
        runs.save(stopped);
        combine(token, company, a, b).andExpect(status().isBadRequest());
        stopped.setStatus(AvatarRun.READY);
        runs.save(stopped);

        long otherCustomer = customer(token, "Bright Dental");
        long elsewhere = ready(token, otherCustomer, "Other customer");
        combine(token, company, a, elsewhere).andExpect(status().isBadRequest());

        String ownerB = register();
        long theirs = ready(ownerB, customer(ownerB), "Another agency");
        combine(token, company, a, theirs).andExpect(status().isNotFound());
        combine(ownerB, company, a, b).andExpect(status().isNotFound());
        assertThat(ok(call(token, HttpMethod.GET, "/api/companies/" + company + "/avatar-runs", null))).hasSize(2);
    }

    @Test
    void aStrategistCanCombineButAnAnalystCannot() throws Exception {
        String token = register();
        long company = customer(token);
        long a = ready(token, company, "A");
        long b = ready(token, company, "B");
        TenantContext.set(runs.findById(a).orElseThrow().getTenantId(), null);
        var request = new com.cmo2.avatars.dto.AvatarDtos.CombineRequest(null, List.of(a, b));

        as("ANALYST");
        assertThatThrownBy(() -> lab.combine(company, request)).isInstanceOf(AccessDeniedException.class);
        as("STRATEGIST");
        assertThat(lab.combine(company, request).run().title()).isEqualTo("Master avatar");
    }

    private static void as(String role) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                role, null, List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    @Test
    void anAttemptStartsFromCompetitorsWithTheirPagesAndWritesMarketLanguageOutsideTheProfile() throws Exception {
        when(intake.fromSite(startsWith("https://rival."), any(), anyInt(), anyInt())).thenAnswer(inv -> new com.cmo2.studio.service.SourceIntake.Extracted(
                "Rival Solar", "LINK", "Rival Solar: cheapest panels in the county, installs in 6 weeks.", inv.getArgument(0), null, null));
        when(intake.fromSite(startsWith("https://down."), any(), anyInt(), anyInt())).thenThrow(ApiException.badRequest("That page answered 503"));
        String token = register();
        long company = customer(token);
        String path = "/api/companies/" + company + "/avatar-runs";

        // At most 5 competitors; each needs reviews or a page; 200 characters of reviews in all.
        List<Map<String, Object>> six = new java.util.ArrayList<>();
        for (int i = 0; i < 6; i++) six.add(Map.of("name", "C" + i, "reviews", REVIEWS));
        call(token, HttpMethod.POST, path, Map.of("title", "x", "competitors", six)).andExpect(status().isBadRequest());
        call(token, HttpMethod.POST, path, Map.of("title", "x", "competitors", List.of(
                Map.of("name", "Empty"), Map.of("name", "B", "reviews", REVIEWS)))).andExpect(status().isBadRequest());
        call(token, HttpMethod.POST, path, Map.of("title", "x", "competitors", List.of(Map.of("name", "A", "reviews", "Too short"))))
                .andExpect(status().isBadRequest());
        call(token, HttpMethod.POST, path, Map.of("title", "x", "competitors", List.of(
                Map.of("name", "A", "reviews", REVIEWS, "link", "ftp://nope")))).andExpect(status().isBadRequest());

        long run = ok(call(token, HttpMethod.POST, path, Map.of("title", "From rivals", "competitors", List.of(
                Map.of("name", "Rival Solar", "link", "https://rival.example", "reviews", REVIEWS),
                Map.of("name", "Sunny Co", "reviews", "Nobody turned up on the day they promised.\n\n".repeat(3)),
                Map.of("name", "Down Ltd", "link", "https://down.example")))))
                .get("run").get("id").asLong();
        JsonNode done = settled(token, run);
        assertThat(done.get("run").get("status").asText()).isEqualTo("READY");
        assertThat(done.get("sections")).hasSize(14);
        assertThat(done.get("sections").get("QUESTIONS").asText()).contains("While choosing");
        assertThat(done.get("sections").get("FINAL").asText()).contains("Careful Chris");
        assertThat(done.get("competitors").findValuesAsText("name")).containsExactly("Rival Solar", "Sunny Co", "Down Ltd");
        assertThat(done.get("competitors").get(0).get("pageRead").asBoolean()).isTrue();
        assertThat(done.get("competitors").get(2).get("pageRead").asBoolean()).isFalse();
        assertThat(done.get("competitors").get(2).get("note").asText()).contains("503");
        assertThat(done.get("reviews").asText()).contains("Reviews of Rival Solar:").contains("Reviews of Sunny Co:");

        verify(ai, atLeastOnce()).generate(argThat(r -> r != null && "AVATAR:AVATAR".equals(r.kind())
                && r.userPrompt().contains("Reviews of Sunny Co:")
                && r.userPrompt().contains("DATA: competitor page: Rival Solar (https://rival.example)\nRival Solar: cheapest panels")));
        // Each market tool reads every step before it; the final avatar reads all thirteen.
        verify(ai, atLeastOnce()).generate(argThat(r -> r != null && "AVATAR:NEEDS".equals(r.kind())
                && r.userPrompt().contains("DATA: Common colloquialisms (already written)")
                && r.userPrompt().contains("DATA: Preferred method 2 (already written)") && !r.userPrompt().contains("competitor page")));
        verify(ai, atLeastOnce()).generate(argThat(r -> r != null && "AVATAR:FINAL".equals(r.kind())
                && r.userPrompt().contains("DATA: Relevant phrases (already written)")
                && r.userPrompt().contains("DATA: Customer avatar (already written)")));

        // Only the final avatar goes to the profile, so the identity block doesn't carry all thirteen steps.
        assertThat(done.get("profileText").asText()).isEqualTo(done.get("sections").get("FINAL").asText());
        ok(call(token, HttpMethod.POST, "/api/avatar-runs/" + run + "/save-to-profile", null));
        assertThat(aiIsTold(token, company)).contains("Careful Chris").doesNotContain("Relevant phrases");
        assertThat(ok(call(token, HttpMethod.GET, "/api/avatar-runs/" + run, null)).get("run").get("live").asBoolean()).isTrue();

        // Running again from market language keeps the competitors.
        JsonNode again = ok(call(token, HttpMethod.POST, "/api/avatar-runs/" + run + "/rerun?from=METHOD", null));
        JsonNode second = settled(token, again.get("run").get("id").asLong());
        assertThat(second.get("competitors")).hasSize(3);
    }

    @Test
    void severalAvatarsCanBeSavedAndOnlyThePrimaryOneIsInTheProfile() throws Exception {
        String token = register();
        long company = customer(token);
        long a = ready(token, company, "Homeowners");
        long b = ready(token, company, "Landlords");
        String path = "/api/companies/" + company + "/avatar-runs";

        // Fields are read from the final avatar, and the attempt carries the avatar's name.
        JsonNode first = ok(call(token, HttpMethod.GET, "/api/avatar-runs/" + a, null));
        assertThat(first.get("fields").get("name").asText()).isEqualTo("Careful Chris");
        assertThat(first.get("fields").get("personalityTypes").get(0).asText()).isEqualTo("ISTJ");
        assertThat(first.get("run").get("name").asText()).isEqualTo("Careful Chris");
        verify(team, atLeastOnce()).notify(any(), argThat(t -> t != null && t.contains("\"Homeowners\"") && t.contains("is ready")));

        // The first one saved becomes primary; the next stays saved only.
        JsonNode savedA = ok(call(token, HttpMethod.POST, "/api/avatar-runs/" + a + "/save", null));
        assertThat(savedA.get("run").get("primary").asBoolean()).isTrue();
        assertThat(savedA.get("run").get("live").asBoolean()).isTrue();
        ok(call(token, HttpMethod.PUT, "/api/avatar-runs/" + b + "/sections/FINAL", Map.of("text", "### Who\n- Landlord Lucy owns three flats")));
        JsonNode savedB = ok(call(token, HttpMethod.POST, "/api/avatar-runs/" + b + "/save", null));
        assertThat(savedB.get("run").get("saved").asBoolean()).isTrue();
        assertThat(savedB.get("run").get("primary").asBoolean()).isFalse();
        assertThat(aiIsTold(token, company)).contains("Careful Chris").doesNotContain("Landlord Lucy");

        // Making the second primary puts it in the profile; the first stays saved.
        ok(call(token, HttpMethod.POST, "/api/avatar-runs/" + b + "/primary", null));
        assertThat(aiIsTold(token, company)).contains("Landlord Lucy");
        JsonNode list = ok(call(token, HttpMethod.GET, path, null));
        assertThat(list.findValues("primary").stream().filter(JsonNode::asBoolean).count()).isEqualTo(1);
        assertThat(list.get(0).get("id").asLong()).isEqualTo(b);
        assertThat(list.get(1).get("saved").asBoolean()).isTrue();

        // The primary can't be taken off the saved list; another can.
        call(token, HttpMethod.DELETE, "/api/avatar-runs/" + b + "/save", null).andExpect(status().isBadRequest());
        assertThat(ok(call(token, HttpMethod.DELETE, "/api/avatar-runs/" + a + "/save", null)).get("run").get("saved").asBoolean()).isFalse();

        // Sending to Notion needs Notion connected.
        String error = call(token, HttpMethod.POST, "/api/avatar-runs/" + b + "/to-notion", null)
                .andExpect(status().isBadRequest()).andReturn().getResponse().getContentAsString();
        assertThat(error).contains("Connect Notion");
    }

    @Test
    void anAvatarSavedBeforeThereWereSeveralBecomesThePrimaryOne() throws Exception {
        String token = register();
        long company = customer(token);
        long run = ready(token, company, "Older");
        String text = ok(call(token, HttpMethod.GET, "/api/avatar-runs/" + run, null)).get("profileText").asText();
        ok(call(token, HttpMethod.PUT, "/api/companies/" + company + "/profile/avatar", Map.of("content", text)));

        JsonNode list = ok(call(token, HttpMethod.GET, "/api/companies/" + company + "/avatar-runs", null));
        assertThat(list.get(0).get("saved").asBoolean()).isTrue();
        assertThat(list.get(0).get("primary").asBoolean()).isTrue();
    }

    @Test
    void editingAStepMarksTheFinalAvatarOlderUntilItIsRewritten() throws Exception {
        String token = register();
        long company = customer(token);
        long run = ready(token, company, "Homeowners");
        ok(call(token, HttpMethod.POST, "/api/avatar-runs/" + run + "/save", null));

        JsonNode edited = ok(call(token, HttpMethod.PUT, "/api/avatar-runs/" + run + "/sections/PAINS",
                Map.of("text", "- Afraid of hidden fees")));
        assertThat(edited.get("run").get("finalStale").asBoolean()).isTrue();

        JsonNode started = ok(call(token, HttpMethod.POST, "/api/avatar-runs/" + run + "/rewrite-final", null));
        assertThat(started.get("run").get("status").asText()).isEqualTo("RUNNING");
        assertThat(started.get("sections").has("FINAL")).isFalse();
        JsonNode done = settled(token, run);
        assertThat(done.get("run").get("status").asText()).isEqualTo("READY");
        assertThat(done.get("run").get("finalStale").asBoolean()).isFalse();
        assertThat(done.get("sections")).hasSize(14);
        assertThat(done.get("sections").get("PAINS").asText()).isEqualTo("- Afraid of hidden fees");
        assertThat(done.get("fields").get("name").asText()).isEqualTo("Careful Chris");
        verify(ai, atLeastOnce()).generate(argThat(r -> r != null && "AVATAR:FINAL".equals(r.kind())
                && r.userPrompt().contains("Afraid of hidden fees")));
        // Still the primary; the profile is updated when the owner says so.
        assertThat(done.get("run").get("primary").asBoolean()).isTrue();
    }

    @Test
    void anAttemptStillFinishesWhenTheFieldsCantBeRead() throws Exception {
        doThrow(ApiException.badRequest("no fields")).when(ai).generateJson(
                argThat(r -> r != null && "AVATAR_FIELDS".equals(r.kind())), any(), eq(AvatarDtos.AvatarFields.class));
        String token = register();
        JsonNode done = settled(token, start(token, customer(token)));
        assertThat(done.get("run").get("status").asText()).isEqualTo("READY");
        assertThat(done.path("fields").isNull()).isTrue();
    }

    @Test
    void reviewsAreReadFromAReviewsPageButNotFromGoogle() throws Exception {
        when(intake.fromLink(startsWith("https://www.trustpilot."), any())).thenAnswer(inv -> new com.cmo2.studio.service.SourceIntake.Extracted(
                "Rival", "LINK", "Five stars, they finally explained the warranty properly.\n".repeat(6), inv.getArgument(0), null, null));
        when(intake.fromLink(startsWith("https://www.yelp."), any())).thenAnswer(inv -> new com.cmo2.studio.service.SourceIntake.Extracted(
                "Rival", "LINK", "Ok.", inv.getArgument(0), null, null));
        String token = register();
        long company = customer(token);
        String path = "/api/companies/" + company + "/avatar-runs";

        call(token, HttpMethod.POST, path, Map.of("title", "x", "competitors", List.of(
                Map.of("name", "Rival", "reviewsLink", "https://www.google.com/maps/place/Rival")))).andExpect(status().isBadRequest());

        long run = ok(call(token, HttpMethod.POST, path, Map.of("title", "From a reviews page", "competitors", List.of(
                Map.of("name", "Rival", "reviewsLink", "https://www.trustpilot.com/review/rival.example")))))
                .get("run").get("id").asLong();
        JsonNode done = settled(token, run);
        assertThat(done.get("run").get("status").asText()).isEqualTo("READY");
        assertThat(done.get("competitors").get(0).get("linkedReviewChars").asInt()).isGreaterThan(200);
        assertThat(done.get("reviews").asText()).startsWith("Reviews of Rival (from https://www.trustpilot.com/review/rival.example):");
        verify(ai, atLeastOnce()).generate(argThat(r -> r != null && "AVATAR:AVATAR".equals(r.kind())
                && r.userPrompt().contains("explained the warranty properly")));

        // Too little read from the reviews page: the attempt stops and says so.
        long thin = ok(call(token, HttpMethod.POST, path, Map.of("title", "Thin", "competitors", List.of(
                Map.of("name", "Rival", "reviewsLink", "https://www.yelp.com/biz/rival")))))
                .get("run").get("id").asLong();
        JsonNode failed = settled(token, thin);
        assertThat(failed.get("run").get("status").asText()).isEqualTo("FAILED");
        assertThat(failed.get("note").asText()).contains("Not enough reviews");
    }
}
