package com.confia.invoicing.domain;

import com.confia.kernel.DomainException;

/**
 * The request was not decided within 72 hours. Published to clients as the Problem Details code {@code invoice-void-request-expired}.
 */
public final class InvoiceVoidRequestExpiredException extends DomainException {

    public static final String CODE = "invoice-void-request-expired";

    public InvoiceVoidRequestExpiredException() {
        super(CODE, "the void request expired 72 hours after it was made");
    }
}
