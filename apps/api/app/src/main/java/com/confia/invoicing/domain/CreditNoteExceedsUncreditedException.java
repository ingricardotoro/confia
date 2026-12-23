package com.confia.invoicing.domain;

import com.confia.kernel.DomainException;

/**
 * A line of a credit note asks for more than what earlier credit notes left of the invoice line (INV-29). Published to clients as the Problem Details code {@code credit-note-exceeds-uncredited}.
 */
public final class CreditNoteExceedsUncreditedException extends DomainException {

    public static final String CODE = "credit-note-exceeds-uncredited";

    public CreditNoteExceedsUncreditedException() {
        super(CODE, "a credit note line asks for more than what is left of the invoice line");
    }
}
