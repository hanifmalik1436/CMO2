package com.cmo2.avatars.os;

import com.cmo2.shared.tenancy.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * One run of an Avatar OS step for a customer. Every run is kept; the owner marks at most one per
 * step as in use, and later steps read that one (or the newest finished one when none is marked).
 */
@Entity
@Table(name = "avatar_os_works")
@Getter
@Setter
public class AvatarOsWork extends BaseTenantEntity {

    public static final String RUNNING = "RUNNING";
    public static final String READY = "READY";
    public static final String FAILED = "FAILED";

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 24, columnDefinition = "VARCHAR(24)")
    private AvatarOsStep step;

    @Column(nullable = false, length = 200)
    private String title;

    @Column(nullable = false, length = 16)
    private String status = RUNNING;

    /** What the owner gave, plus the text read from links: JSON ({@link AvatarOsInputs.Given}). */
    @Column(name = "inputs_json", columnDefinition = "LONGTEXT")
    private String inputsJson;

    /** The result: JSON ({@link AvatarOsOutput}). Null until written; a chat step has none before its write-up. */
    @Column(name = "output_json", columnDefinition = "LONGTEXT")
    private String outputJson;

    @Column(length = 500)
    private String note;

    @Column(name = "in_use", nullable = false)
    private boolean inUse;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    /** The saved avatar this run was built on; null means the customer's primary one. */
    @Column(name = "avatar_run_id")
    private Long avatarRunId;
}
