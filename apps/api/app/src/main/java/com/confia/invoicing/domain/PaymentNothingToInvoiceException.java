package com.confia.invoicing.domain;

import com.confia.kernel.DomainException;

/**
 * The confirmed payment was applied to no charge (what was paid stayed as a credit), so there is nothing to put on an invoice: the
 * invoice of an advance is out of this cut. Published to clients as the Problem Details code {@code payment-nothing-to-invoice}.
 */
public final class PaymentNothingToInvoiceException extends DomainException {

    public static final String CODE = "payment-nothing-to-invoice";

    public PaymentNothingToInvoiceException() {
        super(CODE, "the payment was applied to no charge, so there is nothing to invoice");
    }
}
