package com.cmo2.customers.domain;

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
 * What CMO² knows about one customer beyond the company row. Offer, audience, banned topics and
 * notes are written by the owner; the rest is copied from the customer's GHL sub-account on each
 * sync, so it is the customer's own description of themselves and is treated as data.
 */
@Entity
@Table(name = "customer_profiles")
@Getter
@Setter
public class CustomerProfile extends BaseTenantEntity {

    @Column(name = "company_id", nullable = false, unique = true)
    private Long companyId;

    @Column(length = 1000)
    private String offer;

    /** The core offer in full (Avatar OS): what, who for, price, what's included, guarantee, proof. */
    @Column(name = "offer_details", columnDefinition = "LONGTEXT")
    private String offerDetails;

    /** The owner skipped the core offer for now; saving an offer clears it. */
    @Column(name = "offer_skipped", nullable = false)
    private boolean offerSkipped;

    @Column(length = 1000)
    private String audience;

    /** Who the business sells to, in full: saved from the Avatar Lab or written by the owner. */
    @Column(columnDefinition = "LONGTEXT")
    private String avatar;

    @Column(name = "avatar_updated_at")
    private Instant avatarUpdatedAt;

    /** The positioning the owner chose in Avatar OS; every AI call for the customer gets it. */
    @Column(columnDefinition = "LONGTEXT")
    private String positioning;

    /** The brand story the owner chose in Avatar OS; every AI call for the customer gets it. */
    @Column(name = "brand_story", columnDefinition = "LONGTEXT")
    private String brandStory;

    @Column(name = "banned_topics", length = 1000)
    private String bannedTopics;

    @Column(columnDefinition = "LONGTEXT")
    private String notes;

    @Column(name = "ghl_business_name", length = 160)
    private String ghlBusinessName;

    @Column(length = 120)
    private String city;

    @Column(length = 80)
    private String country;

    @Column(length = 40)
    private String phone;

    @Column(length = 160)
    private String email;

    /** Comma-separated channel names, e.g. "facebook,instagram". */
    @Column(name = "social_channels", length = 500)
    private String socialChannels;

    @Column(name = "facts_synced_at")
    private Instant factsSyncedAt;

    /** The customer's logo in their GHL media, uploaded by the owner; used in landing pages, emails and blog posts. */
    @Column(name = "logo_url", length = 2048)
    private String logoUrl;

    @Column(name = "logo_name", length = 255)
    private String logoName;

    /** Whether approved drafts for this customer get a Spanish copy (written when the English draft is approved). */
    @Column(name = "spanish_copies", nullable = false)
    private boolean spanishCopies = true;

    /** The lead capture link SMS campaigns use: a GHL form, a ManyChat link, or none. */
    @Enumerated(EnumType.STRING)
    @Column(name = "capture_mode", nullable = false, length = 16)
    private CaptureMode captureMode = CaptureMode.NONE;

    @Column(name = "capture_form_id", length = 64)
    private String captureFormId;

    @Column(name = "capture_form_name", length = 255)
    private String captureFormName;

    /** A pasted form link, e.g. on a white-label domain; used instead of the form id. */
    @Column(name = "capture_form_url", length = 512)
    private String captureFormUrl;

    @Column(name = "capture_manychat_url", length = 512)
    private String captureManychatUrl;
}
