package com.cmo2.strangeloop.orchestrator;

import com.cmo2.ai.AiBatchCallFinishedEvent;
import com.cmo2.ai.AiBatchCalls;
import com.cmo2.strangeloop.domain.IterationStatus;
import com.cmo2.strangeloop.domain.LoopIteration;
import com.cmo2.strangeloop.repository.LoopIterationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Resumes a scheduled cycle when the Batch API has answered its waiting AI call (or failed, in
 * which case the stage asks live). The cycle runs again from its first unfinished stage, which
 * finds the answer and carries on: the same path a cycle takes after a crash.
 */
@Component
public class LoopBatchResumer {

    private static final Logger log = LoggerFactory.getLogger(LoopBatchResumer.class);

    private final LoopIterationRepository iterations;
    private final AiBatchCalls batchCalls;
    private final LoopRunner runner;

    public LoopBatchResumer(LoopIterationRepository iterations, AiBatchCalls batchCalls, LoopRunner runner) {
        this.iterations = iterations;
        this.batchCalls = batchCalls;
        this.runner = runner;
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void onFinished(AiBatchCallFinishedEvent event) {
        if (event.iterationId() == null) return;
        try {
            LoopIteration it = iterations.findById(event.iterationId())
                    .filter(i -> i.getTenantId().equals(event.tenantId()))
                    .orElse(null);
            if (it == null || it.getStatus() != IterationStatus.RUNNING) return;
            if (batchCalls.waitingFor(event.tenantId(), it.getId()) > 0) return; // another answer is still due
            runner.submit(it.getId(), it.getTenantId(), it.getCompanyId(), it.getIterationNo());
        } catch (RuntimeException e) {
            log.warn("Couldn't resume cycle {} after its batched AI call: {}", event.iterationId(), e.getMessage());
        }
    }
}
