package com.confia.invoicing.domain;

import com.confia.kernel.DomainException;

/**
 * The payment already has an invoice, issued with another Idempotency-Key: at most one invoice per payment (the same key answers the invoice that exists). Published to clients as the Problem Details code {@code payment-already-invoiced}.
 */
public final class PaymentAlreadyInvoicedException extends DomainException {

    public static final String CODE = "payment-already-invoiced";

    public PaymentAlreadyInvoicedException() {
        super(CODE, "the payment already has an invoice");
    }
}
