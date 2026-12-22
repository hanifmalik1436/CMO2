package com.cmo2.ai;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Which customer (and, inside a Strange Loop cycle, which iteration and stage) the AI calls on
 * this thread are for. {@link AiService} uses it to record each call against the customer and to
 * apply the customer's own token ceiling. Always opened with try-with-resources, so a pooled
 * thread never keeps a stale scope; nested scopes restore the outer one on close.
 */
public final class AiCallScope implements AutoCloseable {

    /**
     * @param batchable  true in a stage of a scheduled cycle: its strategy calls may go through the
     *                   provider's Batch API and wait for the answer (see {@link AiService#generate})
     * @param batchCalls counts the stage's batched calls, so each call has the same number every time
     *                   the stage runs
     */
    public record Scope(Long companyId, Long iterationId, String stage, boolean batchable, AtomicInteger batchCalls) {
        static final Scope NONE = new Scope(null, null, null);

        public Scope(Long companyId, Long iterationId, String stage) {
            this(companyId, iterationId, stage, false, new AtomicInteger());
        }

        /** The number of this stage's next batched call: 1, 2, … in the order the stage makes them. */
        int nextBatchCall() {
            return batchCalls.incrementAndGet();
        }
    }

    private static final ThreadLocal<Scope> CURRENT = new ThreadLocal<>();

    private final Scope previous;

    private AiCallScope(Scope scope) {
        this.previous = CURRENT.get();
        CURRENT.set(scope);
    }

    public static AiCallScope forCompany(Long companyId) {
        return new AiCallScope(new Scope(companyId, null, null));
    }

    public static AiCallScope forStage(Long companyId, Long iterationId, String stage) {
        return new AiCallScope(new Scope(companyId, iterationId, stage));
    }

    /**
     * A Strange Loop stage. With {@code batchable}, its strategy calls may go through the provider's
     * Batch API (half price, answered later): the stage then pauses with {@link AiDeferredException}.
     */
    public static AiCallScope forStage(Long companyId, Long iterationId, String stage, boolean batchable) {
        return new AiCallScope(new Scope(companyId, iterationId, stage, batchable, new AtomicInteger()));
    }

    public static Scope current() {
        Scope s = CURRENT.get();
        return s == null ? Scope.NONE : s;
    }

    @Override
    public void close() {
        if (previous == null) CURRENT.remove();
        else CURRENT.set(previous);
    }
}
