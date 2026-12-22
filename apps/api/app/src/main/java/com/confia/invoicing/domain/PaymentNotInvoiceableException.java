package com.confia.invoicing.domain;

import com.confia.kernel.DomainException;

/**
 * Only a confirmed payment is invoiced: a declared, rejected or reversed one is not. Published to clients as the Problem Details code {@code payment-not-invoiceable}.
 */
public final class PaymentNotInvoiceableException extends DomainException {

    public static final String CODE = "payment-not-invoiceable";

    public PaymentNotInvoiceableException() {
        super(CODE, "only a confirmed payment is invoiced");
    }
}
