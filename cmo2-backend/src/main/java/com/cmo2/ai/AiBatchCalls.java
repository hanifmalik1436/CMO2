package com.cmo2.ai;

import com.cmo2.ai.AiMessages.AiRequest;
import com.cmo2.ai.AiMessages.AiResult;
import com.cmo2.ai.AiRouter.Route;
import com.cmo2.ai.domain.AiBatchCall;
import com.cmo2.ai.provider.AiProvider;
import com.cmo2.ai.provider.BatchingAiProvider;
import com.cmo2.ai.provider.BatchingAiProvider.BatchPoll;
import com.cmo2.ai.repository.AiBatchCallRepository;
import com.cmo2.shared.security.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/**
 * Stage 1, 2 and 5 strategy calls of scheduled Strange Loop cycles, sent through the provider's
 * Batch API (about half the price; answered within minutes to 24 hours). The request is exactly the
 * one a live call would send, so the answer is the same kind of answer: only its arrival is later.
 *
 * <p>How a stage uses it ({@link AiService#generate}): its n-th strategy call looks here first. No
 * row yet: the request is submitted and the stage pauses ({@link AiDeferredException}). Still
 * waiting: the stage pauses again. Answer here: the stage gets it and carries on. Failed (provider
 * error, expired, refused): the stage asks live instead, so a cycle never stalls on the Batch API.
 * {@link #poll} collects answers every minute and announces each with {@link AiBatchCallFinishedEvent},
 * which resumes the cycle.
 */
@Service
public class AiBatchCalls {

    private static final Logger log = LoggerFactory.getLogger(AiBatchCalls.class);
    private static final List<String> FINISHED = List.of(AiBatchCall.CONSUMED, AiBatchCall.FAILED);

    enum State { NONE, WAITING, READY, FAILED }

    /** @param firstUse false when the stage already used (and metered) this answer, e.g. after a crash */
    record Lookup(State state, AiResult result, boolean firstUse) {}

    private final AiBatchCallRepository repository;
    private final AiRouter router;
    private final ApplicationEventPublisher events;
    private final boolean enabled;
    private final Duration giveUpAfter;

    public AiBatchCalls(AiBatchCallRepository repository, AiRouter router, ApplicationEventPublisher events,
                        @Value("${cmo2.loop.batch-ai:true}") boolean enabled,
                        @Value("${cmo2.ai.batch.give-up-hours:25}") long giveUpHours) {
        this.repository = repository;
        this.router = router;
        this.events = events;
        this.enabled = enabled;
        this.giveUpAfter = Duration.ofHours(giveUpHours);
    }

    /** Whether this call goes through the Batch API: a strategy call in a scheduled cycle, to a provider that batches. */
    boolean applies(AiCallScope.Scope scope, AiRequest request, Route route) {
        return enabled && scope.batchable() && scope.iterationId() != null && scope.stage() != null
                && request.tier() == AiModelTier.STRATEGY && route.provider() instanceof BatchingAiProvider;
    }

    /** What's known about the stage's {@code callNo}-th batched call; takes a ready answer for use. */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Lookup lookup(AiCallScope.Scope scope, int callNo) {
        Optional<AiBatchCall> found = repository.findByTenantIdAndIterationIdAndStageAndCallNo(
                TenantContext.requireTenantId(), scope.iterationId(), scope.stage(), callNo);
        if (found.isEmpty()) return new Lookup(State.NONE, null, false);
        AiBatchCall call = found.get();
        return switch (call.getStatus()) {
            case AiBatchCall.SUBMITTED -> new Lookup(State.WAITING, null, false);
            case AiBatchCall.READY -> {
                call.setStatus(AiBatchCall.CONSUMED);
                repository.save(call);
                yield new Lookup(State.READY, result(call), true);
            }
            case AiBatchCall.CONSUMED -> new Lookup(State.READY, result(call), false);
            default -> new Lookup(State.FAILED, null, false);
        };
    }

    /**
     * Submits the call. True when it's on its way (the stage should wait); false when it couldn't be
     * sent, recorded as failed so the stage asks live now and on any later run.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean submit(AiCallScope.Scope scope, int callNo, AiRequest request, Route route) {
        BatchingAiProvider provider = (BatchingAiProvider) route.provider();
        AiBatchCall call = new AiBatchCall();
        call.setTenantId(TenantContext.requireTenantId());
        call.setCompanyId(scope.companyId());
        call.setIterationId(scope.iterationId());
        call.setStage(scope.stage());
        call.setCallNo(callNo);
        call.setKind(clip(request.kind() == null ? "UNKNOWN" : request.kind(), 64));
        call.setProvider(provider.name());
        call.setModel(clip(route.model(), 80));
        call.setSubmittedAt(Instant.now());
        boolean sent;
        try {
            call.setBatchId(provider.submitBatch(customId(scope, callNo), request, route.model()));
            call.setStatus(AiBatchCall.SUBMITTED);
            sent = true;
        } catch (RuntimeException e) {
            log.warn("Couldn't send {} for cycle {} to the Batch API; asking live: {}", request.kind(), scope.iterationId(), e.getMessage());
            call.setStatus(AiBatchCall.FAILED);
            call.setError(clip("Not sent: " + e.getMessage(), 1000));
            sent = false;
        }
        repository.save(call);
        return sent;
    }

    /** Internal (the cycle resumer): how many of the cycle's batched calls are still waiting. */
    @Transactional(readOnly = true)
    public long waitingFor(Long tenantId, Long iterationId) {
        return repository.countByTenantIdAndIterationIdAndStatus(tenantId, iterationId, AiBatchCall.SUBMITTED);
    }

    /** Collects answers from the provider and announces each one, which resumes its cycle. */
    @Scheduled(fixedDelayString = "${cmo2.ai.batch.poll-ms:60000}", initialDelayString = "${cmo2.ai.batch.poll-ms:60000}")
    public void poll() {
        List<AiBatchCall> waiting;
        try {
            waiting = repository.findByStatusOrderByIdAsc(AiBatchCall.SUBMITTED);
        } catch (RuntimeException e) {
            log.warn("Couldn't read the batched AI calls: {}", e.getMessage());
            return;
        }
        for (AiBatchCall call : waiting) {
            try {
                if (check(call)) {
                    events.publishEvent(new AiBatchCallFinishedEvent(call.getTenantId(), call.getCompanyId(), call.getIterationId()));
                }
            } catch (RuntimeException e) {
                log.warn("Couldn't check batched AI call {}: {}", call.getId(), e.getMessage());
            }
        }
    }

    /** True when the call has finished (answered, or failed): its row is updated. */
    private boolean check(AiBatchCall call) {
        AiProvider provider = router.provider(call.getProvider());
        BatchPoll poll;
        if (!(provider instanceof BatchingAiProvider batching) || !provider.isConfigured()) {
            poll = BatchPoll.failed("The " + call.getProvider() + " provider isn't available any more");
        } else {
            try {
                poll = batching.pollBatch(call.getBatchId(), customId(call));
            } catch (RuntimeException e) {
                // The provider couldn't be asked: try again next minute, unless it's been too long.
                poll = BatchPoll.pending();
                log.debug("Batch {} not checked yet: {}", call.getBatchId(), e.getMessage());
            }
        }
        if (poll.state() == BatchingAiProvider.BatchState.PENDING) {
            if (call.getSubmittedAt() == null || call.getSubmittedAt().plus(giveUpAfter).isAfter(Instant.now())) {
                return false;
            }
            poll = BatchPoll.failed("No answer from the Batch API within " + giveUpAfter.toHours() + " hours");
        }
        call.setCompletedAt(Instant.now());
        if (poll.state() == BatchingAiProvider.BatchState.SUCCEEDED) {
            AiResult r = poll.result();
            call.setStatus(AiBatchCall.READY);
            call.setResultText(r.text());
            call.setResultModel(clip(r.model(), 80));
            call.setInputTokens(r.inputTokens());
            call.setOutputTokens(r.outputTokens());
            call.setCacheReadTokens(r.cacheReadTokens());
            call.setCacheWriteTokens(r.cacheWriteTokens());
        } else {
            call.setStatus(AiBatchCall.FAILED);
            call.setError(clip(poll.error(), 1000));
            log.warn("Batched {} for cycle {} failed ({}); the stage will ask live", call.getKind(), call.getIterationId(), poll.error());
        }
        repository.save(call);
        return true;
    }

    /** Answers already used, or that never came, are kept 30 days: they hold prompts' answers. */
    @Scheduled(cron = "${cmo2.ai.batch.cleanup-cron:0 40 3 * * *}")
    @Transactional
    public void cleanUp() {
        int removed = repository.deleteFinishedBefore(FINISHED, Instant.now().minus(Duration.ofDays(30)));
        if (removed > 0) log.info("Removed {} old batched AI calls", removed);
    }

    private static AiResult result(AiBatchCall call) {
        return new AiResult(call.getResultText() == null ? "" : call.getResultText(), call.getInputTokens(),
                call.getOutputTokens(), call.getResultModel() == null ? call.getModel() : call.getResultModel(),
                call.getCacheReadTokens(), call.getCacheWriteTokens());
    }

    /** The provider's id for the request: letters, digits, '-' and '_' only, at most 64 characters. */
    static String customId(AiCallScope.Scope scope, int callNo) {
        return "cmo2-" + scope.iterationId() + "-" + scope.stage() + "-" + callNo;
    }

    private static String customId(AiBatchCall call) {
        return "cmo2-" + call.getIterationId() + "-" + call.getStage() + "-" + call.getCallNo();
    }

    private static String clip(String s, int max) {
        if (s == null) return null;
        return s.length() <= max ? s : s.substring(0, max);
    }
}
