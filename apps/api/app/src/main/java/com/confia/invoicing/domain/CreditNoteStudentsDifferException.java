package com.confia.invoicing.domain;

import com.confia.kernel.DomainException;

/**
 * The charges a credit note would credit do not all belong to the student of the payment: a note credits ONE student, because the
 * credit it leaves is one row of the student of the payment (docs/cortes/invoicing-credit-notes.md). Published to clients as the
 * Problem Details code {@code credit-note-students-differ}.
 */
public final class CreditNoteStudentsDifferException extends DomainException {

    public static final String CODE = "credit-note-students-differ";

    public CreditNoteStudentsDifferException() {
        super(CODE, "a credit note credits the charges of one student, the one of the payment");
    }
}
