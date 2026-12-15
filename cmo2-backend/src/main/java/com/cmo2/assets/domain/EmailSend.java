package com.cmo2.assets.domain;

import com.cmo2.shared.tenancy.BaseTenantEntity;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

/**
 * One email to one contact. A row is never sent twice: one that may have gone out without GHL
 * confirming it is UNCONFIRMED, and nothing retries it.
 */
@Entity
@Table(name = "email_sends")
@Getter
@Setter
public class EmailSend extends BaseTenantEntity {

    public static final String PENDING = "PENDING";
    /** Being sent right now; after a restart this means "may have been sent". */
    public static final String SENDING = "SENDING";
    public static final String SCHEDULED = "SCHEDULED";
    public static final String SENT = "SENT";
    public static final String FAILED = "FAILED";
    public static final String UNCONFIRMED = "UNCONFIRMED";
    public static final String CANCELLED = "CANCELLED";

    @Column(name = "company_id", nullable = false)
    private Long companyId;

    @Column(name = "asset_id", nullable = false)
    private Long assetId;

    /** Null for a test email. */
    @Column(name = "deployment_id")
    private Long deploymentId;

    @Column(name = "contact_id", nullable = false, length = 64)
    private String contactId;

    @Column(length = 320)
    private String email;

    @Column(nullable = false)
    private boolean test;

    @Column(nullable = false, length = 16)
    private String status = PENDING;

    @Column(name = "message_id", length = 64)
    private String messageId;

    @Column(length = 500)
    private String error;

    @Column(name = "scheduled_for")
    private Instant scheduledFor;
}
