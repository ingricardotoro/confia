package com.confia.payments.application;

import com.confia.cashbox.application.api.CashPaymentReversals;
import com.confia.kernel.InstitutionId;
import com.confia.ledger.application.api.LedgerPostingApi;
import com.confia.payments.application.api.InvoicedPayments;
import com.confia.payments.domain.CashSessionNotOpenException;
import com.confia.payments.domain.CreditRefundedException;
import com.confia.payments.domain.CreditTransferredException;
import com.confia.payments.domain.Payment;
import com.confia.payments.domain.PaymentInvoicedException;
import com.confia.payments.domain.PaymentMethod;
import com.confia.payments.domain.PaymentNotReversibleException;
import com.confia.payments.domain.PaymentReversalDecision;
import com.confia.payments.domain.PaymentReversalRequest;
import com.confia.payments.domain.PaymentStatus;
import com.confia.payments.domain.ResourceNotFoundException;
import com.confia.payments.domain.ReversalReason;
import com.confia.shared.audit.AuditLogWriter;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.IdempotencyPayloadMismatchException;
import com.confia.shared.security.TransactionRunner;
import com.confia.students.application.directory.StudentDirectory;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * The decision on a request to reverse a payment (docs/cortes/payments-reversal.md): another person approves it, and then in ONE
 * database transaction the ledger posts the {@code REVERSAL} that mirrors the posting of the payment, a cash payment takes its
 * money out of the session where it was collected, the decision that names both is inserted and the payment moves to {@code
 * reversed}; or rejects it with a reason and nothing happens to any account. Either the approval is complete or nothing happened. The
 * payment and its allocations are never edited: the allocations of a reversed payment stop counting.
 *
 * <p>Approval, in the lock order of the whole financial flow (the student sub-account first, ADR-0010): (1) the key is looked up; (2)
 * the request is read, so what is not in the institution of the actor is absent; (3) the one who requested it is refused, before any
 * lock; (4) the sub-account of the student is locked {@code FOR UPDATE}, so an approval, a payment and a void take turns; (5) under
 * the lock the key is read again, the payment row is locked and read again, and the rules of the domain run (another person,
 * nobody decided, within 72 hours by the server clock, the payment still confirmed); (6) a cash payment takes its money out of its
 * session, which is locked and must still be open; (7) the ledger reverses, dated the day of the approval in America/Tegucigalpa;
 * (8) the decision is inserted, the status moves and the audit entry is written. The database repeats the rules in triggers.
 *
 * <p>A rejection has no ledger to lock. A rejection and an approval that race on the same request resolve in the database: the
 * decision is unique per request, the one that commits second is rolled back whole and answers {@code
 * payment-reversal-already-decided}. The ledger keeps a fixed sentence as the reason; the typed reason lives in the request and in
 * the rejection, and only its SHA-256 reaches the audit trail. The body can run twice (retry on deadlock) and produces no effect
 * outside the transaction.
 */
public final class DecidePaymentReversal {

    /** The reason the ledger keeps for the reversal: the free text may name a person and lives only in the request of payments. */
    static final String LEDGER_REASON = "Payment reversed: see payments_payment_reversal";

    private final TransactionRunner transactionRunner;
    private final PaymentRepository payments;
    private final ScopedPayments scoped;
    private final PaymentDecisionRepository transferDecisions;
    private final PaymentReversalRepository reversals;
    private final CreditTransferRepository transfers;
    private final CreditRefundRepository refunds;
    private final CashPaymentReversals cash;
    private final InvoicedPayments invoiced;
    private final LedgerPostingApi ledger;
    private final PaymentReversalViews views;
    private final AuditLogWriter auditLogWriter;
    private final Clock clock;

    public DecidePaymentReversal(TransactionRunner transactionRunner, PaymentRepository payments,
            PaymentDecisionRepository transferDecisions, PaymentReversalRepository reversals,
            CreditTransferRepository transfers, CreditRefundRepository refunds, StudentDirectory students,
            CashPaymentReversals cash, InvoicedPayments invoiced, LedgerPostingApi ledger, PaymentScope scope,
            AuditLogWriter auditLogWriter, Clock clock) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.payments = Objects.requireNonNull(payments, "payments");
        this.scoped = new ScopedPayments(payments, scope);
        this.transferDecisions = Objects.requireNonNull(transferDecisions, "transferDecisions");
        this.reversals = Objects.requireNonNull(reversals, "reversals");
        this.transfers = Objects.requireNonNull(transfers, "transfers");
        this.refunds = Objects.requireNonNull(refunds, "refunds");
        this.cash = Objects.requireNonNull(cash, "cash");
        this.invoiced = Objects.requireNonNull(invoiced, "invoiced");
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.views = new PaymentReversalViews(students);
        this.auditLogWriter = Objects.requireNonNull(auditLogWriter, "auditLogWriter");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Approves the request: the ledger reverses the payment and, for cash, the money leaves the session.
     *
     * @throws com.confia.payments.domain.IdempotencyKeyRequiredException when the key is missing
     * @throws IdempotencyPayloadMismatchException when the key was used for another request
     * @throws ResourceNotFoundException when the request is not in the institution of the actor
     * @throws com.confia.payments.domain.SelfApprovalForbiddenException when the actor requested it
     * @throws com.confia.payments.domain.PaymentReversalAlreadyDecidedException when it was approved or rejected before
     * @throws com.confia.payments.domain.ApprovalExpiredException when more than 72 hours passed since the request
     * @throws PaymentNotReversibleException when the payment is no longer confirmed or the ledger refuses the reversal
     * @throws PaymentInvoicedException when an invoice was issued for the payment after the request was made
     * @throws CashSessionNotOpenException when the payment is cash and its session is no longer open
     */
    public PaymentReversalView approve(AuthenticatedActor actor, String requestId, String idempotencyKey, UUID reversalId) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(reversalId, "reversalId");
        String hash = PaymentRequests.hash("reversal-approve", actor.accountId(), reversalId);
        return decide(actor, requestId, idempotencyKey, hash, reversalId, null);
    }

    /**
     * Rejects the request with the reason, from 20 to 500 characters: nothing is posted and the payment stays confirmed.
     *
     * @throws com.confia.payments.domain.InvalidPaymentsValueException when the reason is out of its bounds
     */
    public PaymentReversalView reject(AuthenticatedActor actor, String requestId, String idempotencyKey, UUID reversalId,
            String reason) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(reversalId, "reversalId");
        ReversalReason because = ReversalReason.of(reason);
        String hash = PaymentRequests.hash("reversal-reject", actor.accountId(), reversalId, because.text());
        return decide(actor, requestId, idempotencyKey, hash, reversalId, because);
    }

    private PaymentReversalView decide(AuthenticatedActor actor, String requestId, String idempotencyKey, String hash,
            UUID reversalId, ReversalReason rejection) {
        UUID auditRequestId = PaymentRequests.requestId(Objects.requireNonNull(requestId, "requestId"));
        String key = PaymentRequests.key(idempotencyKey);
        InstitutionId institution = new InstitutionId(actor.institutionId());
        try {
            return attempt(actor, auditRequestId, institution, key, hash, reversalId, rejection);
        } catch (RequestKeyTakenException lostTheRace) {
            try {
                return attempt(actor, auditRequestId, institution, key, hash, reversalId, rejection);
            } catch (RequestKeyTakenException again) {
                throw new IdempotencyPayloadMismatchException();
            }
        }
    }

    private PaymentReversalView attempt(AuthenticatedActor actor, UUID auditRequestId, InstitutionId institution, String key,
            String hash, UUID reversalId, ReversalReason rejection) {
        return transactionRunner.execute(actor.securityContext(auditRequestId.toString()), () -> {
            Optional<PaymentReversalDecision> replay = reversals.findDecisionByKey(institution, key);
            if (replay.isPresent()) {
                return answerReplay(institution, replay.get(), hash);
            }
            PaymentReversalRequest request = reversals.findRequest(institution, reversalId)
                    .orElseThrow(ResourceNotFoundException::new);
            // The one check that needs no lock: whoever requested it does not even wait for the account of the student.
            request.requireNotRequester(actor.accountId());
            Payment read = scoped.find(actor, institution, request.paymentId()).orElseThrow(ResourceNotFoundException::new);
            LedgerPostingApi.Actor ledgerActor = PaymentPoster.ledgerActor(actor, auditRequestId);
            if (rejection == null) {
                // The lock comes before the second reading: what another approval, a payment or a void committed while this
                // waited is seen now.
                ledger.lockStudentAccounts(ledgerActor,
                        List.of(new LedgerPostingApi.AccountKey(read.studentId(), read.amount().currency())));
                Optional<PaymentReversalDecision> underLock = reversals.findDecisionByKey(institution, key);
                if (underLock.isPresent()) {
                    return answerReplay(institution, underLock.get(), hash);
                }
            }
            Optional<PaymentReversalDecision> existing = reversals.findDecision(institution, reversalId);
            Instant now = clock.instant();
            PaymentReversalDecision decision;
            if (rejection == null) {
                decision = approval(actor, auditRequestId, institution, ledgerActor, request, existing, now, key, hash);
            } else {
                decision = request.reject(existing, UUID.randomUUID(), actor.accountId(), rejection, now, key, hash);
                reversals.insertDecision(institution, decision);
                auditLogWriter.append(PaymentsAudit.reversalRejected(actor, auditRequestId, request, decision));
            }
            return views.of(institution, request, decision, now);
        });
    }

    /** Takes the cash out, posts the reversal, inserts the decision that names both and moves the status; every rule ran first. */
    private PaymentReversalDecision approval(AuthenticatedActor actor, UUID auditRequestId, InstitutionId institution,
            LedgerPostingApi.Actor ledgerActor, PaymentReversalRequest request, Optional<PaymentReversalDecision> existing,
            Instant now, String key, String hash) {
        // The payment row is locked and read again: a second approval or a rejection that committed while this waited is seen now.
        Payment payment = payments.findForUpdate(institution, request.paymentId()).orElseThrow(ResourceNotFoundException::new);
        request.requireDecidable(existing, actor.accountId(), now);
        payment.requireReversible();
        if (invoiced.hasInvoice(institution, payment.id())) {
            // An invoice issued after the request was made: the payment row is locked, and the issuance locks it too.
            throw new PaymentInvoicedException();
        }
        if (transfers.paymentHasTransfers(institution, payment.id())) {
            // Read under the lock of the student sub-account, which a transfer approval takes too: one of the two goes first.
            throw new CreditTransferredException();
        }
        if (refunds.paymentHasRefunds(institution, payment.id())) {
            // Read under the same lock: an approval of a refund of this student takes it too, so one of the two goes first.
            throw new CreditRefundedException();
        }
        UUID cashMovement = null;
        if (payment.method() == PaymentMethod.CASH) {
            cashMovement = cash.recordPaymentOut(actor, auditRequestId, payment.id(), payment.cashSessionId(), payment.amount())
                    .orElseThrow(CashSessionNotOpenException::new).movementId();
        }
        UUID original = payment.method() == PaymentMethod.CASH ? payment.ledgerTransactionId()
                : transferDecisions.findByPayment(institution, payment.id())
                        .map(decision -> decision.ledgerTransactionId()).orElseThrow(PaymentNotReversibleException::new);
        LocalDate today = PaymentRequests.today(clock);
        LedgerPostingApi.Posted reversal;
        try {
            reversal = ledger.reverseCharge(ledgerActor, new LedgerPostingApi.ChargeReversal(original,
                    PaymentPoster.SOURCE_MODULE, today, LEDGER_REASON, "payments:reversal:" + request.id()));
        } catch (LedgerPostingApi.ReversalRefusedException refused) {
            throw new PaymentNotReversibleException();
        }
        if (!reversal.created()) {
            // A reversal under this key exists but no decision names it: the records disagree, and nothing is written.
            throw new PaymentNotReversibleException();
        }
        PaymentReversalDecision decision = request.approve(existing, payment, UUID.randomUUID(), actor.accountId(), now,
                reversal.transactionId(), cashMovement, key, hash);
        reversals.insertDecision(institution, decision);
        payments.advanceStatus(institution, payment.id(), PaymentStatus.REVERSED);
        auditLogWriter.append(PaymentsAudit.reversed(actor, auditRequestId, request, decision));
        return decision;
    }

    private PaymentReversalView answerReplay(InstitutionId institution, PaymentReversalDecision existing, String hash) {
        if (!existing.answers(hash)) {
            throw new IdempotencyPayloadMismatchException();
        }
        PaymentReversalRequest request = reversals.findRequest(institution, existing.requestId())
                .orElseThrow(ResourceNotFoundException::new);
        return views.of(institution, request, existing, clock.instant());
    }
}
