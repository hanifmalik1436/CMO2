package com.cmo2.ai;

/**
 * Thrown by {@link AiService} in a scheduled Strange Loop stage when its call went to the provider's
 * Batch API and the answer isn't back yet. It isn't an {@link com.cmo2.shared.exceptions.ApiException},
 * so stages don't mistake it for "AI unavailable" and fall back: it passes up to the loop runner,
 * which pauses the cycle at this stage and resumes it when the answer arrives.
 */
public class AiDeferredException extends RuntimeException {

    private final Long iterationId;

    public AiDeferredException(Long iterationId, String message) {
        super(message, null, false, false);
        this.iterationId = iterationId;
    }

    public Long iterationId() {
        return iterationId;
    }
}
