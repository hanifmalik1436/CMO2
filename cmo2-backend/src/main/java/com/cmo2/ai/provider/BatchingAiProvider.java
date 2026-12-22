package com.cmo2.ai.provider;

import com.cmo2.ai.AiMessages.AiRequest;
import com.cmo2.ai.AiMessages.AiResult;

/**
 * A provider that also takes requests through a Batch API: answered within minutes to 24 hours,
 * for about half the price. The request and the answer are the same as a live call's.
 */
public interface BatchingAiProvider extends AiProvider {

    /** Sends one request as a batch; returns the provider's batch id. Throws if it couldn't be sent. */
    String submitBatch(String customId, AiRequest request, String modelId);

    /** The batch's outcome so far. Throws if the provider couldn't be asked (try again later). */
    BatchPoll pollBatch(String batchId, String customId);

    enum BatchState { PENDING, SUCCEEDED, FAILED }

    /** @param result set when SUCCEEDED; @param error set when FAILED */
    record BatchPoll(BatchState state, AiResult result, String error) {
        public static BatchPoll pending() {
            return new BatchPoll(BatchState.PENDING, null, null);
        }

        public static BatchPoll succeeded(AiResult result) {
            return new BatchPoll(BatchState.SUCCEEDED, result, null);
        }

        public static BatchPoll failed(String error) {
            return new BatchPoll(BatchState.FAILED, null, error);
        }
    }
}
