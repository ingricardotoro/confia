package com.confia.invoicing.domain;

import com.confia.kernel.DomainException;

/**
 * The request already has a decision: a request is decided once. Published to clients as the Problem Details code {@code invoice-void-request-already-decided}.
 */
public final class InvoiceVoidRequestDecidedException extends DomainException {

    public static final String CODE = "invoice-void-request-already-decided";

    public InvoiceVoidRequestDecidedException() {
        super(CODE, "the void request already has a decision");
    }
}
