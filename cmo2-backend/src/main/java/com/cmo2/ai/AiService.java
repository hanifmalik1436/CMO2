package com.cmo2.ai;

import com.cmo2.ai.AiMessages.AiRequest;
import com.cmo2.ai.AiMessages.AiResult;
import com.cmo2.ai.AiRouter.Route;
import com.cmo2.shared.exceptions.ApiException;
import com.cmo2.shared.security.TenantContext;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;

/**
 * The single, provider-agnostic entry point for ALL AI calls (NON-NEGOTIABLE RULE #8).
 * Enforces the per-tenant budget via {@link CostGuard} and the per-customer budget, routes each task
 * to its provider and model via {@link AiRouter}, meters tokens via {@link TokenAccountant}, and
 * records every call (prompt and response) via {@link AiInteractionRecorder}. No module ever
 * calls a provider SDK directly.
 */
@Service
public class AiService {

    private static final Logger log = LoggerFactory.getLogger(AiService.class);
    static final int JSON_ATTEMPTS = 2;

    private final AiRouter router;
    private final CostGuard costGuard;
    private final TokenAccountant tokenAccountant;
    private final AiInteractionRecorder interactions;
    private final AiBatchCalls batchCalls;
    private final long companyMonthlyCeiling;
    private final ObjectMapper json = new ObjectMapper();

    public AiService(AiRouter router,
                     CostGuard costGuard,
                     TokenAccountant tokenAccountant,
                     AiInteractionRecorder interactions,
                     AiBatchCalls batchCalls,
                     @Value("${cmo2.ai.company-monthly-token-ceiling:2000000}") long companyMonthlyCeiling) {
        this.router = router;
        this.costGuard = costGuard;
        this.tokenAccountant = tokenAccountant;
        this.interactions = interactions;
        this.batchCalls = batchCalls;
        this.companyMonthlyCeiling = companyMonthlyCeiling;
    }

    /**
     * Budget-checked, metered AI generation. Must be called within a tenant context.
     *
     * <p>In a stage of a scheduled Strange Loop cycle, strategy calls go through the provider's Batch
     * API ({@link AiBatchCalls}): the first time, the request is submitted and this throws
     * {@link AiDeferredException} so the cycle pauses; when the stage runs again after the answer
     * arrives, the same call returns it. If the Batch API fails, the call is made live.
     */
    public AiResult generate(AiRequest request) {
        AiCallScope.Scope scope = AiCallScope.current();
        Route route = router.route(request.tier());

        if (batchCalls.applies(scope, request, route)) {
            int callNo = scope.nextBatchCall();
            AiBatchCalls.Lookup found = batchCalls.lookup(scope, callNo);
            switch (found.state()) {
                case READY -> {
                    // Already paid for and within budget when it was sent: only metered the first time it's used.
                    if (found.firstUse()) meter(request, found.result(), scope, route);
                    return found.result();
                }
                case WAITING -> throw new AiDeferredException(scope.iterationId(),
                        request.kind() + " is waiting for the Batch API");
                case NONE -> {
                    assertWithinBudgets(scope);
                    if (batchCalls.submit(scope, callNo, request, route)) {
                        throw new AiDeferredException(scope.iterationId(), request.kind() + " was sent to the Batch API");
                    }
                }
                case FAILED -> { /* asked live below */ }
            }
        }

        assertWithinBudgets(scope);
        AiResult result = route.provider().generate(request, route.model());
        meter(request, result, scope, route);
        return result;
    }

    private void assertWithinBudgets(AiCallScope.Scope scope) {
        costGuard.assertWithinBudget();
        if (scope.companyId() != null) {
            assertCompanyWithinBudget(scope.companyId());
        }
    }

    private void meter(AiRequest request, AiResult result, AiCallScope.Scope scope, Route route) {
        tokenAccountant.record(result.budgetTokens());
        try {
            interactions.record(request, result, scope);
        } catch (RuntimeException e) {
            log.warn("Could not record AI call ({}): {}", request.kind(), e.getMessage());
        }
        log.debug("AI call: provider={} tier={} model={} tokens={} cacheRead={} cacheWrite={}",
                route.provider().name(), request.tier(), result.model(), result.totalTokens(),
                result.cacheReadTokens(), result.cacheWriteTokens());
    }

    /**
     * Speech to text (Content Studio recordings and audio uploads), budget-checked and recorded like
     * any other call. Must be called within a tenant context and, for a customer, an
     * {@link AiCallScope}. The audio isn't stored; the call log keeps the file name, size and transcript.
     */
    public AiResult transcribe(byte[] audio, String filename, String mimeType) {
        AiCallScope.Scope scope = AiCallScope.current();
        costGuard.assertWithinBudget();
        if (scope.companyId() != null) {
            assertCompanyWithinBudget(scope.companyId());
        }
        Route route = router.route(AiModelTier.TRANSCRIPTION);
        AiResult raw = route.provider().transcribe(audio, filename, mimeType, route.model());
        // Speech-to-text isn't always billed in tokens; count the transcript so budgets still move.
        long estimated = raw.inputTokens() + raw.outputTokens() == 0 ? Math.max(1, raw.text().length() / 4) : 0;
        AiResult result = new AiResult(raw.text(), raw.inputTokens(), raw.outputTokens() + estimated, raw.model());

        AiRequest asked = new AiRequest(null, "[audio file \"" + filename + "\", " + (audio.length / 1024) + " KB, "
                + mimeType + "]", AiModelTier.TRANSCRIPTION, "TRANSCRIPTION", 0);
        tokenAccountant.record(result.budgetTokens());
        try {
            interactions.record(asked, result, scope);
        } catch (RuntimeException e) {
            log.warn("Could not record AI call (TRANSCRIPTION): {}", e.getMessage());
        }
        return result;
    }

    /**
     * Asks for JSON matching {@code schema} (the provider's structured-output mode gets a copy without
     * length and count limits) and checks the whole schema here. One repair attempt, which names
     * what was wrong; both attempts are metered and recorded like any other call.
     *
     * @throws ApiException 502 if no attempt produced matching JSON
     */
    public JsonNode generateJson(AiRequest request, Map<String, Object> schema) {
        AiRequest structured = request.withJsonSchema(schema);
        String problem = null;
        for (int attempt = 1; attempt <= JSON_ATTEMPTS; attempt++) {
            AiRequest r = problem == null ? structured : structured.withUserPrompt(request.userPrompt()
                    + "\n\nYour previous answer was rejected (" + problem + "). Reply with JSON that matches the schema exactly.").withCacheBreaks(structured.cacheBreaks());
            AiResult result = generate(r);
            try {
                JsonNode value = json.readTree(stripFences(result.text()));
                List<String> problems = value == null ? List.of("empty answer") : JsonSchemas.validate(schema, value);
                if (problems.isEmpty()) {
                    return value;
                }
                problem = String.join("; ", problems.subList(0, Math.min(5, problems.size())));
            } catch (Exception e) {
                problem = "not valid JSON";
            }
            if (attempt < JSON_ATTEMPTS) {
                log.debug("AI JSON answer for {} rejected (attempt {}): {}", request.kind(), attempt, problem);
            } else {
                log.warn("AI JSON answer for {} rejected (attempt {}): {}", request.kind(), attempt, problem);
            }
        }
        throw new ApiException(HttpStatus.BAD_GATEWAY, "The AI's answer didn't match the expected format: " + problem);
    }

    /** Typed form of {@link #generateJson(AiRequest, Map)}. */
    public <T> T generateJson(AiRequest request, Map<String, Object> schema, Class<T> type) {
        try {
            return json.treeToValue(generateJson(request, schema), type);
        } catch (JsonProcessingException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "The AI's answer couldn't be read: " + e.getOriginalMessage());
        }
    }

    /** Some models wrap JSON in a ```json fence even in JSON mode. */
    static String stripFences(String text) {
        if (text == null) return "";
        String t = text.strip();
        if (t.startsWith("```")) {
            int firstNewline = t.indexOf('\n');
            int lastFence = t.lastIndexOf("```");
            if (firstNewline > 0 && lastFence > firstNewline) {
                return t.substring(firstNewline + 1, lastFence).strip();
            }
        }
        return t;
    }

    /** A customer's own monthly ceiling, so one customer's loop can't spend the agency's whole budget. */
    private void assertCompanyWithinBudget(Long companyId) {
        if (companyMonthlyCeiling <= 0) return;
        long used = interactions.companyTokensThisMonth(TenantContext.requireTenantId(), companyId);
        if (used >= companyMonthlyCeiling) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "This customer has used its monthly AI budget ("
                    + companyMonthlyCeiling + " tokens). Raise cmo2.ai.company-monthly-token-ceiling to continue.");
        }
    }
}
