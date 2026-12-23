package com.confia.payments.application;

import com.confia.kernel.InstitutionId;
import com.confia.payments.application.api.CreditNoteCredits;
import com.confia.payments.domain.Payment;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.TransactionRunner;
import java.time.Clock;
import java.util.Objects;
import java.util.UUID;

/**
 * The implementation of {@link CreditNoteCredits}: it builds the credit row with the domain ({@link Payment#creditNoteCredit}) and
 * inserts it, once, in the transaction of the credit note. It adds no rule beyond the domain's and does no arithmetic: the amount is
 * the one of the note. The key and the hash of the row are derived from the note, so a second credit for the same note is refused by
 * the database (one row per note) and never replays another request's answer.
 */
public final class CreditNoteCreditService implements CreditNoteCredits {

    private final TransactionRunner transactionRunner;
    private final PaymentRepository payments;
    private final Clock clock;

    public CreditNoteCreditService(TransactionRunner transactionRunner, PaymentRepository payments, Clock clock) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.payments = Objects.requireNonNull(payments, "payments");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    @Override
    public RecordedCredit record(AuthenticatedActor actor, InstitutionId institutionId, CreditNoteCredit credit) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(institutionId, "institutionId");
        Objects.requireNonNull(credit, "credit");
        if (!transactionRunner.isTransactionActive()) {
            throw new IllegalStateException("the credit of a credit note is written inside the transaction of the note");
        }
        UUID id = UUID.randomUUID();
        String key = "credit-note:" + credit.creditNoteId();
        String hash = PaymentRequests.hash("credit-note-credit", credit.creditNoteId(), credit.studentId(),
                credit.amount().toPlainString(), credit.amount().currency().name(), credit.receivedOn());
        Payment row = Payment.creditNoteCredit(id, credit.studentId(), credit.amount(), credit.receivedOn(),
                credit.creditNoteId(), credit.ledgerTransactionId(), actor.accountId(), clock.instant(), key, hash);
        payments.insert(institutionId, row);
        return new RecordedCredit(id);
    }
}
