package com.confia.payments.application.api;

import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import com.confia.shared.security.AuthenticatedActor;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * Input port through which {@code invoicing} leaves the student the credit that a credit note creates (docs/cortes/invoicing-credit-notes.md):
 * a confirmed row of {@code payments} of source credit note, method {@code CREDIT_NOTE}, linked to the note and to the ledger transaction
 * that posted it. Every existing flow (apply, transfer, refund) then reads it as any other credit: what the student holds is derived
 * from these rows, never stored as a balance.
 *
 * <p>It runs inside the transaction of the caller, after the credit note and its ledger transaction exist (the database proves both
 * when the row is written), opens no transaction and applies no security context. The database refuses a row whose student is not the
 * student of the payment the note's invoice was issued for, whose amount or day differ from the note, or that is not posted by the
 * CREDIT_NOTE transaction of that note.
 */
public interface CreditNoteCredits {

    /**
     * Records the credit and answers its identifier.
     *
     * @throws IllegalStateException when no transaction of the caller is active
     */
    RecordedCredit record(AuthenticatedActor actor, InstitutionId institutionId, CreditNoteCredit credit);

    /**
     * What the credit of a note is: the student, the note, the ledger transaction that posted it, the amount (the grand total of the
     * note) and the day of the note in the time zone of the institution.
     */
    record CreditNoteCredit(UUID studentId, UUID creditNoteId, UUID ledgerTransactionId, Money amount, LocalDate receivedOn) {

        public CreditNoteCredit {
            Objects.requireNonNull(studentId, "studentId");
            Objects.requireNonNull(creditNoteId, "creditNoteId");
            Objects.requireNonNull(ledgerTransactionId, "ledgerTransactionId");
            Objects.requireNonNull(amount, "amount");
            Objects.requireNonNull(receivedOn, "receivedOn");
        }
    }

    /** The row that was written. */
    record RecordedCredit(UUID paymentId) {
    }
}
