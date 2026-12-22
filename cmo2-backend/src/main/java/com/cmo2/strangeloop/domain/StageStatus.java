package com.cmo2.strangeloop.domain;

public enum StageStatus {
    PENDING,
    RUNNING,
    /** Paused until the Batch API answers this stage's AI call; the cycle resumes here. */
    WAITING_AI,
    COMPLETED,
    FAILED
}
