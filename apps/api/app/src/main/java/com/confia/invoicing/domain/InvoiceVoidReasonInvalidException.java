package com.confia.invoicing.domain;

import com.confia.kernel.DomainException;

/**
 * The reason code is not in the catalog or the text is shorter than 20 or longer than 500 characters, or holds a control or format character. Published to clients as the Problem Details code {@code invoice-void-reason-invalid}.
 */
public final class InvoiceVoidReasonInvalidException extends DomainException {

    public static final String CODE = "invoice-void-reason-invalid";

    public InvoiceVoidReasonInvalidException() {
        super(CODE, "the reason of a void is not in the catalog or its text is not 20 to 500 characters without control characters");
    }
}
