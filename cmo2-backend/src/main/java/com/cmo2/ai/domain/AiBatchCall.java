package com.cmo2.ai.domain;

import com.cmo2.shared.tenancy.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * One AI call of a scheduled Strange Loop cycle sent through the provider's Batch API. It's keyed
 * by the cycle, the stage and the stage's n-th batched call, so when the stage runs again after the
 * answer arrives, the same call finds its answer here instead of asking again.
 */
@Entity
@Table(name = "ai_batch_calls")
@Getter
@Setter
public class AiBatchCall extends BaseTenantEntity {

    public static final String SUBMITTED = "SUBMITTED";
    /** The answer is here and hasn't been used yet. */
    public static final String READY = "READY";
    /** The answer was used (and metered) by the stage. */
    public static final String CONSUMED = "CONSUMED";
    /** No answer (provider error, expired, refused): the stage asks live instead. */
    public static final String FAILED = "FAILED";

    @Column(name = "company_id")
    private Long companyId;

    @Column(name = "iteration_id", nullable = false)
    private Long iterationId;

    @Column(nullable = false, length = 24)
    private String stage;

    @Column(name = "call_no", nullable = false)
    private Integer callNo;

    @Column(nullable = false, length = 64)
    private String kind;

    @Column(nullable = false, length = 32)
    private String provider;

    @Column(nullable = false, length = 80)
    private String model;

    @Column(name = "batch_id", length = 128)
    private String batchId;

    @Column(nullable = false, length = 16)
    private String status;

    @Column(name = "result_text", columnDefinition = "LONGTEXT")
    private String resultText;

    @Column(name = "result_model", length = 80)
    private String resultModel;

    @Column(name = "input_tokens", nullable = false)
    private long inputTokens;

    @Column(name = "output_tokens", nullable = false)
    private long outputTokens;

    @Column(name = "cache_read_tokens", nullable = false)
    private long cacheReadTokens;

    @Column(name = "cache_write_tokens", nullable = false)
    private long cacheWriteTokens;

    @Column(length = 1000)
    private String error;

    @Column(name = "submitted_at")
    private Instant submittedAt;

    @Column(name = "completed_at")
    private Instant completedAt;
}
