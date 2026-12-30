package com.cmo2.customers.domain;

/** Where a customer's lead capture link goes. */
public enum CaptureMode {
    /** No link: drafts don't ask people to tap anything. */
    NONE,
    /** A hosted form in the customer's GHL sub-account. */
    GHL_FORM,
    /** A ManyChat link (m.me / ig.me) that opens the customer's capture flow. */
    MANYCHAT
}
