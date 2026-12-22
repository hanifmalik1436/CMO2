package com.cmo2.strangeloop;

import com.cmo2.ai.AiBatchCalls;
import com.cmo2.ai.AiMessages.AiRequest;
import com.cmo2.ai.AiMessages.AiResult;
import com.cmo2.ai.provider.AnthropicProvider;
import com.cmo2.ai.provider.BatchingAiProvider.BatchPoll;
import com.cmo2.ai.provider.OpenAiProvider;
import com.cmo2.ai.repository.AiBatchCallRepository;
import com.cmo2.ai.repository.AiInteractionRepository;
import com.cmo2.shared.security.TenantContext;
import com.cmo2.strangeloop.domain.IterationStatus;
import com.cmo2.strangeloop.domain.LoopIteration;
import com.cmo2.strangeloop.domain.StageStatus;
import com.cmo2.strangeloop.domain.TriggerType;
import com.cmo2.strangeloop.orchestrator.LoopOrchestrator;
import com.cmo2.strangeloop.repository.LoopIterationRepository;
import com.cmo2.strangeloop.repository.LoopStageRunRepository;
import com.cmo2.tenancy.repository.CompanyRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * A scheduled cycle sends its strategy call through Claude's Batch API and pauses; when the answer
 * arrives it resumes at that stage and finishes with that answer. A manual run stays live, and a
 * failed batch falls back to a live call. Claude's and OpenAI's HTTP calls are mocks; the loop,
 * routing, recording and the batch bookkeeping are real.
 */
@SpringBootTest(properties = {"cmo2.ai.provider=anthropic", "cmo2.ai.batch.poll-ms=3600000"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class LoopBatchFlowTest {

    static final String PLAN = """
            {"objective":"Book more spring roof surveys","rationale":"Leads are up but few book.",
             "posts":[{"angle":"Spring check","brief":"Remind homeowners storms loosen tiles; offer the free survey."}]}""";

    @Autowired
    MockMvc mvc;
    @Autowired
    ObjectMapper json;
    @Autowired
    LoopOrchestrator orchestrator;
    @Autowired
    CompanyRepository companies;
    @Autowired
    LoopIterationRepository iterations;
    @Autowired
    LoopStageRunRepository stageRuns;
    @Autowired
    AiBatchCalls batchCalls;
    @Autowired
    AiBatchCallRepository batchRows;
    @Autowired
    AiInteractionRepository interactions;

    @MockBean
    AnthropicProvider claude;
    @MockBean
    OpenAiProvider openAi;

    @BeforeEach
    void providers() {
        when(claude.name()).thenReturn("anthropic");
        when(claude.isConfigured()).thenReturn(true);
        when(openAi.name()).thenReturn("openai");
        when(openAi.isConfigured()).thenReturn(true);
        when(claude.generate(any(), anyString())).thenReturn(new AiResult(PLAN, 900, 150, "claude-opus-5-5"));
        when(openAi.generate(any(), anyString())).thenReturn(new AiResult("Spring storms loosen tiles…", 300, 120, "gpt-5"));
    }

    @AfterEach
    void clear() {
        TenantContext.clear();
    }

    private long customer() throws Exception {
        MvcResult res = mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content("""
                        {"email":"batch.%s@example.com","password":"superSecret123","fullName":"Owner","organizationName":"Agency"}
                        """.formatted(UUID.randomUUID())))
                .andExpect(status().isCreated()).andReturn();
        String token = json.readTree(res.getResponse().getContentAsString()).get("accessToken").asText();
        mvc.perform(post("/api/billing/simulate-activation").header("Authorization", "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON).content("{\"plan\":\"PRO\"}")).andExpect(status().isOk());
        MvcResult c = mvc.perform(post("/api/companies").header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Acme Roofing\"}"))
                .andExpect(status().isCreated()).andReturn();
        return json.readTree(c.getResponse().getContentAsString()).get("id").asLong();
    }

    /** Starts a cycle the way the scheduler (or the Run now button) does. */
    private long start(long companyId, TriggerType trigger) {
        TenantContext.set(companies.findById(companyId).orElseThrow().getTenantId(), null);
        try {
            return orchestrator.startCycle(companyId, trigger).getId();
        } finally {
            TenantContext.clear();
        }
    }

    private LoopIteration iteration(long id) {
        return iterations.findById(id).orElseThrow();
    }

    private void awaitWaitingAtStage1(long iterationId) {
        await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(100)).until(() ->
                stageRuns.findByIterationIdAndStageNo(iterationId, 1)
                        .map(r -> r.getStatus() == StageStatus.WAITING_AI).orElse(false));
    }

    private void awaitCompleted(long iterationId) {
        await().atMost(Duration.ofSeconds(15)).pollInterval(Duration.ofMillis(100))
                .until(() -> iteration(iterationId).getStatus() == IterationStatus.COMPLETED);
    }

    @Test
    void aScheduledCyclePausesForTheBatchAnswerThenFinishesWithIt() throws Exception {
        long companyId = customer();
        when(claude.submitBatch(anyString(), any(), anyString())).thenReturn("msgbatch_1");
        when(claude.pollBatch(eq("msgbatch_1"), anyString())).thenReturn(BatchPoll.pending());

        long it = start(companyId, TriggerType.SCHEDULED);
        awaitWaitingAtStage1(it);

        // The plan request went to the Batch API, exactly as a live call would send it; nothing live.
        verify(claude).submitBatch(eq("cmo2-" + it + "-INNOVATION-1"),
                argThat((AiRequest r) -> "CYCLE_PLAN".equals(r.kind()) && r.context().startsWith("CUSTOMER IDENTITY")),
                eq("claude-opus-5-5"));
        verify(claude, never()).generate(any(), anyString());
        assertThat(iteration(it).getStatus()).isEqualTo(IterationStatus.RUNNING);

        // Still processing: the cycle keeps waiting.
        batchCalls.poll();
        assertThat(iteration(it).getStatus()).isEqualTo(IterationStatus.RUNNING);

        // The answer arrives: the cycle resumes at Stage 1, uses it, and finishes.
        when(claude.pollBatch(eq("msgbatch_1"), anyString()))
                .thenReturn(BatchPoll.succeeded(new AiResult(PLAN, 900, 150, "claude-opus-5-5")));
        batchCalls.poll();
        awaitCompleted(it);

        verify(claude, never()).generate(any(), anyString());
        verify(claude, times(1)).submitBatch(anyString(), any(), anyString());
        String stage1 = stageRuns.findByIterationIdAndStageNo(it, 1).orElseThrow().getDataJson();
        assertThat(stage1).contains("Book more spring roof surveys").contains("ai:cycle-plan");
        // The answer is on record once, against the cycle and stage, like a live call.
        Long tenantId = iteration(it).getTenantId();
        assertThat(interactions.findByTenantIdAndCompanyIdOrderByCreatedAtDesc(tenantId, companyId, PageRequest.of(0, 50)))
                .filteredOn(a -> "CYCLE_PLAN".equals(a.getKind()))
                .singleElement()
                .satisfies(a -> {
                    assertThat(a.getIterationId()).isEqualTo(it);
                    assertThat(a.getStage()).isEqualTo("INNOVATION");
                    assertThat(a.getResponseText()).contains("Book more spring roof surveys");
                });
        assertThat(batchRows.findByTenantIdAndIterationIdAndStageAndCallNo(tenantId, it, "INNOVATION", 1))
                .get().satisfies(c -> assertThat(c.getStatus()).isEqualTo("CONSUMED"));
    }

    @Test
    void aFailedBatchFallsBackToALiveCall() throws Exception {
        long companyId = customer();
        when(claude.submitBatch(anyString(), any(), anyString())).thenReturn("msgbatch_2");
        when(claude.pollBatch(eq("msgbatch_2"), anyString())).thenReturn(BatchPoll.failed("The batch expired before it was answered"));

        long it = start(companyId, TriggerType.SCHEDULED);
        awaitWaitingAtStage1(it);
        batchCalls.poll();
        awaitCompleted(it);

        verify(claude, times(1)).generate(argThat(r -> "CYCLE_PLAN".equals(r.kind())), anyString());
        assertThat(stageRuns.findByIterationIdAndStageNo(it, 1).orElseThrow().getDataJson()).contains("ai:cycle-plan");
    }

    @Test
    void aBatchThatCantBeSentIsAskedLiveAtOnce() throws Exception {
        long companyId = customer();
        when(claude.submitBatch(anyString(), any(), anyString())).thenThrow(new IllegalStateException("batches unavailable"));

        long it = start(companyId, TriggerType.SCHEDULED);
        awaitCompleted(it);

        verify(claude, times(1)).generate(argThat(r -> "CYCLE_PLAN".equals(r.kind())), anyString());
    }

    @Test
    void aManualRunStaysLive() throws Exception {
        long companyId = customer();

        long it = start(companyId, TriggerType.MANUAL);
        awaitCompleted(it);

        verify(claude, never()).submitBatch(anyString(), any(), anyString());
        verify(claude, times(1)).generate(argThat(r -> "CYCLE_PLAN".equals(r.kind())), anyString());
    }
}
