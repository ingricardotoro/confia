package com.confia.invoicing.domain;

import com.confia.kernel.DomainException;

/**
 * The invoice was voided: a voided invoice is not credited. Published to clients as the Problem Details code {@code credit-note-invoice-voided}.
 */
public final class CreditNoteInvoiceVoidedException extends DomainException {

    public static final String CODE = "credit-note-invoice-voided";

    public CreditNoteInvoiceVoidedException() {
        super(CODE, "a voided invoice is not credited");
    }
}
