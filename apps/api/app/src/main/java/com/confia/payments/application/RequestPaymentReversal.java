package com.confia.payments.application;

import com.confia.cashbox.application.api.CashPaymentReversals;
import com.confia.kernel.InstitutionId;
import com.confia.payments.application.api.InvoicedPayments;
import com.confia.payments.application.PaymentReversalRepository.ReversalFile;
import com.confia.payments.domain.CashSessionNotOpenException;
import com.confia.payments.domain.CreditRefundedException;
import com.confia.payments.domain.CreditTransferredException;
import com.confia.payments.domain.Payment;
import com.confia.payments.domain.PaymentInvoicedException;
import com.confia.payments.domain.PaymentMethod;
import com.confia.payments.domain.PaymentReversalDecision;
import com.confia.payments.domain.PaymentReversalPendingException;
import com.confia.payments.domain.PaymentReversalRequest;
import com.confia.payments.domain.ResourceNotFoundException;
import com.confia.payments.domain.ReversalReason;
import com.confia.shared.audit.AuditLogWriter;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.IdempotencyPayloadMismatchException;
import com.confia.shared.security.TransactionRunner;
import com.confia.students.application.directory.StudentDirectory;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * The request to reverse a confirmed payment in full (docs/cortes/payments-reversal.md): the payment and a reason, which another
 * person approves before anything touches the ledger or the cash. The request writes NOTHING in the ledger, in the cash or in the
 * payment: it is a record, with the request key and the audit entry, all in ONE database transaction opened by the transactional
 * component. The payment must be confirmed, must have no pending request, and a cash payment needs the session where it was
 * collected to be open (the money has not left the drawer); the approval checks it all again under the locks.
 *
 * <p>The {@code Idempotency-Key} is stored permanently on the request with the hash of what it asked, which includes the actor. The
 * reason may name a person: it is stored only in the request and only its SHA-256 and length reach the audit trail.
 */
public final class RequestPaymentReversal {

    private final TransactionRunner transactionRunner;
    private final PaymentRepository payments;
    private final ScopedPayments scoped;
    private final PaymentReversalRepository reversals;
    private final CreditTransferRepository transfers;
    private final CreditRefundRepository refunds;
    private final CashPaymentReversals cash;
    private final InvoicedPayments invoiced;
    private final PaymentReversalViews views;
    private final AuditLogWriter auditLogWriter;
    private final Clock clock;

    public RequestPaymentReversal(TransactionRunner transactionRunner, PaymentRepository payments,
            PaymentReversalRepository reversals, CreditTransferRepository transfers, CreditRefundRepository refunds,
            StudentDirectory students, CashPaymentReversals cash, InvoicedPayments invoiced, PaymentScope scope,
            AuditLogWriter auditLogWriter, Clock clock) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.payments = Objects.requireNonNull(payments, "payments");
        this.scoped = new ScopedPayments(payments, scope);
        this.reversals = Objects.requireNonNull(reversals, "reversals");
        this.transfers = Objects.requireNonNull(transfers, "transfers");
        this.refunds = Objects.requireNonNull(refunds, "refunds");
        this.cash = Objects.requireNonNull(cash, "cash");
        this.invoiced = Objects.requireNonNull(invoiced, "invoiced");
        this.views = new PaymentReversalViews(students);
        this.auditLogWriter = Objects.requireNonNull(auditLogWriter, "auditLogWriter");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Requests the reversal.
     *
     * @param reason why, from 20 to 500 characters
     * @throws com.confia.payments.domain.IdempotencyKeyRequiredException when the key is missing
     * @throws com.confia.payments.domain.InvalidPaymentsValueException when the reason or the key is out of its bounds
     * @throws IdempotencyPayloadMismatchException when the key was used for another request
     * @throws ResourceNotFoundException when the payment is not in the institution of the actor
     * @throws com.confia.payments.domain.PaymentNotReversibleException when the payment is not confirmed
     * @throws PaymentInvoicedException when the payment has an invoice that is not voided: it is not reversed until the invoice is
     *     voided (a credit note does not free it)
     * @throws PaymentReversalPendingException when another request for the payment waits for a decision
     * @throws CashSessionNotOpenException when the payment is cash and its session is no longer open
     * @throws CreditTransferredException when an allocation of the payment pays a charge of a sibling through an approved transfer
     * @throws CreditRefundedException when a refund approved and not cancelled reserves or paid out credit of the payment
     */
    public PaymentReversalView request(AuthenticatedActor actor, String requestId, String idempotencyKey, UUID paymentId,
            String reason) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(paymentId, "paymentId");
        UUID auditRequestId = PaymentRequests.requestId(Objects.requireNonNull(requestId, "requestId"));
        String key = PaymentRequests.key(idempotencyKey);
        ReversalReason because = ReversalReason.of(reason);
        String hash = PaymentRequests.hash("reversal-request", actor.accountId(), paymentId, because.text());
        InstitutionId institution = new InstitutionId(actor.institutionId());
        try {
            return attempt(actor, auditRequestId, institution, key, paymentId, because, hash);
        } catch (RequestKeyTakenException lostTheRace) {
            // Another request committed the same key first: the second pass finds it by key and answers a replay, or refuses it as
            // another request. A second loss is the same answer, never an internal error.
            try {
                return attempt(actor, auditRequestId, institution, key, paymentId, because, hash);
            } catch (RequestKeyTakenException again) {
                throw new IdempotencyPayloadMismatchException();
            }
        }
    }

    private PaymentReversalView attempt(AuthenticatedActor actor, UUID auditRequestId, InstitutionId institution, String key,
            UUID paymentId, ReversalReason because, String hash) {
        return transactionRunner.execute(actor.securityContext(auditRequestId.toString()), () -> {
            Optional<PaymentReversalRequest> replay = reversals.findRequestByKey(institution, key);
            if (replay.isPresent()) {
                return answerReplay(institution, replay.get(), hash);
            }
            scoped.find(actor, institution, paymentId).orElseThrow(ResourceNotFoundException::new);
            // Locked and read again: a request or an approval that committed while this waited is seen now.
            Payment payment = payments.findForUpdate(institution, paymentId).orElseThrow(ResourceNotFoundException::new);
            Optional<PaymentReversalRequest> underLock = reversals.findRequestByKey(institution, key);
            if (underLock.isPresent()) {
                return answerReplay(institution, underLock.get(), hash);
            }
            payment.requireReversible();
            if (invoiced.hasInvoice(institution, paymentId)) {
                // Read under the lock of the payment row, which the issuance of its invoice takes too: one of the two goes first.
                throw new PaymentInvoicedException();
            }
            if (transfers.paymentHasTransfers(institution, paymentId)) {
                throw new CreditTransferredException();
            }
            if (refunds.paymentHasRefunds(institution, paymentId)) {
                throw new CreditRefundedException();
            }
            Instant now = clock.instant();
            Optional<ReversalFile> latest = reversals.findLatestByPayment(institution, paymentId);
            if (latest.isPresent() && latest.get().decision() == null && !latest.get().request().expiredAt(now)) {
                throw new PaymentReversalPendingException();
            }
            if (payment.method() == PaymentMethod.CASH && !cash.isSessionOpen(actor, payment.cashSessionId())) {
                throw new CashSessionNotOpenException();
            }
            PaymentReversalRequest request = PaymentReversalRequest.open(UUID.randomUUID(), payment, because,
                    actor.accountId(), now, key, hash);
            reversals.insertRequest(institution, request);
            auditLogWriter.append(PaymentsAudit.reversalRequested(actor, auditRequestId, request));
            return views.of(institution, request, null, now);
        });
    }

    private PaymentReversalView answerReplay(InstitutionId institution, PaymentReversalRequest existing, String hash) {
        if (!existing.answers(hash)) {
            throw new IdempotencyPayloadMismatchException();
        }
        PaymentReversalDecision decision = reversals.findDecision(institution, existing.id()).orElse(null);
        return views.of(institution, existing, decision, clock.instant());
    }
}
