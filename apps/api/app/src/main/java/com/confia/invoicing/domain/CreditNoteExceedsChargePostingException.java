package com.confia.invoicing.domain;

import com.confia.kernel.DomainException;

/**
 * The credit notes of a charge would credit more than the ledger posting of the charge recorded, net of the notes already issued
 * (the cap per charge of docs/cortes/invoicing-credit-notes.md, "Libro mayor"). Published to clients as the Problem Details code {@code
 * credit-note-exceeds-charge-posting}.
 */
public final class CreditNoteExceedsChargePostingException extends DomainException {

    public static final String CODE = "credit-note-exceeds-charge-posting";

    public CreditNoteExceedsChargePostingException() {
        super(CODE, "the credit notes of a charge would credit more than its ledger posting recorded");
    }
}
