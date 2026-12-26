package com.confia.payments.domain;

import com.confia.kernel.DomainException;

/**
 * The payment has an invoice that is not voided, so it is not reversed: voiding the invoice frees the payment, while a credit note
 * corrects the invoice and leaves the payment as it is (docs/cortes/invoicing-invoice-voids.md). Published to clients as the Problem
 * Details code {@code payment-invoiced}.
 */
public final class PaymentInvoicedException extends DomainException {

    public static final String CODE = "payment-invoiced";

    public PaymentInvoicedException() {
        super(CODE, "the payment has an invoice that is not voided and is not reversed until the invoice is voided");
    }
}
