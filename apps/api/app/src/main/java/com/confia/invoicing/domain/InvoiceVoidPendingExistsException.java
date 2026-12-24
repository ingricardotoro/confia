package com.confia.invoicing.domain;

import com.confia.kernel.DomainException;

/**
 * The invoice already has a void request that is neither decided nor expired. Published to clients as the Problem Details code {@code invoice-void-request-pending}.
 */
public final class InvoiceVoidPendingExistsException extends DomainException {

    public static final String CODE = "invoice-void-request-pending";

    public InvoiceVoidPendingExistsException() {
        super(CODE, "the invoice already has a pending void request");
    }
}
