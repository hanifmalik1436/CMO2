package com.cmo2.tenancy.domain;

/** How a customer's GoHighLevel account relates to the owner's agency. */
public enum CustomerType {
    /** A sub-account under the owner's GHL agency, opened with the agency's token. */
    AGENCY,
    /** The customer's own GHL account outside the agency, opened with its own credentials. */
    INDIVIDUAL
}
