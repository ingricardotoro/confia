package com.confia.invoicing.domain;

import com.confia.kernel.DomainException;

/**
 * The payment names no guardian and the student has no billing recipient, so there is nobody to issue the invoice to (provisional rule, PENDING VALIDATION WITH THE ACCOUNTANT). Published to clients as the Problem Details code {@code invoice-receiver-missing}.
 */
public final class InvoiceReceiverMissingException extends DomainException {

    public static final String CODE = "invoice-receiver-missing";

    public InvoiceReceiverMissingException() {
        super(CODE, "the payment has no guardian and the student has no billing recipient");
    }
}
