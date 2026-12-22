package com.confia.payments.domain;

import com.confia.kernel.DomainException;

/**
 * The payment has an issued invoice, so it is not reversed: the void and the credit note that would correct the invoice do not exist
 * yet (docs/cortes/invoicing-invoice-issuance.md). Published to clients as the Problem Details code {@code payment-invoiced}.
 */
public final class PaymentInvoicedException extends DomainException {

    public static final String CODE = "payment-invoiced";

    public PaymentInvoicedException() {
        super(CODE, "the payment has an issued invoice and is not reversed until the void and the credit note exist");
    }
}
