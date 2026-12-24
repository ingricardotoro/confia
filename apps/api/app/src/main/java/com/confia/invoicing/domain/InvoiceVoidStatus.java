package com.confia.invoicing.domain;

/** The state of a void request, derived from its decision and from the clock; it is never stored (as the payment reversal). */
public enum InvoiceVoidStatus {
    PENDING, APPROVED, REJECTED, EXPIRED
}
