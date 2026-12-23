package com.confia.invoicing.domain;

import com.confia.kernel.DomainException;

/**
 * The reason {@code other} of a credit note needs a text that says which one. Published to clients as the Problem Details code {@code credit-note-reason-required}.
 */
public final class CreditNoteReasonRequiredException extends DomainException {

    public static final String CODE = "credit-note-reason-required";

    public CreditNoteReasonRequiredException() {
        super(CODE, "the reason other needs a text");
    }
}
