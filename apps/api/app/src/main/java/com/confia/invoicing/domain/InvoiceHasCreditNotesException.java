package com.confia.invoicing.domain;

import com.confia.kernel.DomainException;

/**
 * The invoice is credited or has credit notes: it is corrected with a credit note, not voided (docs/cortes/invoicing-invoice-voids.md). Published to clients as the Problem Details code {@code invoice-has-credit-notes}.
 */
public final class InvoiceHasCreditNotesException extends DomainException {

    public static final String CODE = "invoice-has-credit-notes";

    public InvoiceHasCreditNotesException() {
        super(CODE, "an invoice with credit notes is corrected with a credit note, not voided");
    }
}
