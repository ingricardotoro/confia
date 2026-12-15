package com.confia.payments.application;

import com.confia.cashbox.application.api.CashRefunds;
import com.confia.charges.application.api.PayableCharges;
import com.confia.kernel.CurrencyCode;
import com.confia.kernel.InstitutionId;
import com.confia.ledger.application.api.LedgerAccountDirectory;
import com.confia.ledger.application.api.LedgerPostingApi;
import com.confia.payments.application.CreditRefundRepository.RefundFile;
import com.confia.payments.domain.CashSessionNotOpenException;
import com.confia.payments.domain.CreditRefundCancellation;
import com.confia.payments.domain.CreditRefundDecision;
import com.confia.payments.domain.CreditRefundDelivery;
import com.confia.payments.domain.CreditRefundRequest;
import com.confia.payments.domain.PaymentMethod;
import com.confia.payments.domain.PostingAccounts;
import com.confia.payments.domain.ResourceNotFoundException;
import com.confia.payments.domain.TransferReference;
import com.confia.shared.audit.AuditLogWriter;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.IdempotencyPayloadMismatchException;
import com.confia.shared.security.TransactionRunner;
import com.confia.students.application.directory.StudentDirectory;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * The delivery of an approved refund of credit (docs/cortes/payments-credit-refund.md): the moment the money leaves, once per
 * refund. In ONE database transaction, under the lock of the receivable sub-account of the student, the ledger posts the {@code
 * REFUND} transaction that debits that sub-account and credits the cash or the bank account of the payments map, dated the day of
 * the delivery in America/Tegucigalpa; for cash, the open session of the cashier who delivers receives a {@code refund_out}
 * movement that subtracts from its expected cash (and is refused when the expected cash would end below zero); and the delivery that
 * names them is inserted with its audit entry. Either the delivery is complete or nothing happened.
 *
 * <p>Cash is delivered by a cashier with her OWN open session ({@code cash-session-not-open} otherwise); a transfer by whoever made
 * it, who gives the bank and the reference (never an account number). The route decides which: a request for cash is refused on the
 * route of the transfer and the other way around. The lock order is that of the whole financial flow: the key, the request, the
 * sub-account of the student (so a delivery, an approval, a cancellation, a registration, a credit application and a reversal of the
 * student take turns), the key again, the records of the request, then the session of the cashier ({@code FOR UPDATE}, in {@code
 * cashbox}) and the ledger. A delivery and a cancellation that race resolve under that lock: the second one finds the first one
 * and answers {@code credit-refund-already-decided}. The database repeats every rule in a trigger.
 *
 * <p>The body can run twice (retry on deadlock) and produces no effect outside the transaction. The reference of a transfer is a
 * financial identifier: the audit entry carries it masked.
 */
public final class DeliverCreditRefund {

    /** The reason the ledger keeps for the refund: the typed reasons live in the records of payments, never in the ledger. */
    static final String LEDGER_REASON = "Credit refunded: see payments_credit_refund";

    private final TransactionRunner transactionRunner;
    private final CreditRefundRepository refunds;
    private final PaymentPoster poster;
    private final LedgerPostingApi ledger;
    private final CashRefunds cash;
    private final CreditRefundViews views;
    private final AuditLogWriter auditLogWriter;
    private final Clock clock;

    public DeliverCreditRefund(TransactionRunner transactionRunner, StudentDirectory students, CreditRefundRepository refunds,
            PostingAccountRepository postingAccounts, PaymentAllocationRepository allocations, PayableCharges charges,
            LedgerAccountDirectory ledgerAccounts, LedgerPostingApi ledger, CashRefunds cash, AuditLogWriter auditLogWriter,
            Clock clock) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.refunds = Objects.requireNonNull(refunds, "refunds");
        this.poster = new PaymentPoster(ledger, ledgerAccounts, charges, postingAccounts, allocations, clock);
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.cash = Objects.requireNonNull(cash, "cash");
        this.views = new CreditRefundViews(students, refunds);
        this.auditLogWriter = Objects.requireNonNull(auditLogWriter, "auditLogWriter");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Delivers a cash refund: the cashier hands the money over from her own open session.
     *
     * @throws com.confia.payments.domain.IdempotencyKeyRequiredException when the key is missing
     * @throws IdempotencyPayloadMismatchException when the key was used for another request
     * @throws ResourceNotFoundException when the refund is not in the institution of the actor
     * @throws com.confia.payments.domain.InvalidPaymentsValueException when the refund asked for a transfer
     * @throws com.confia.payments.domain.CreditRefundNotApprovedException when nobody approved it yet
     * @throws com.confia.payments.domain.CreditRefundAlreadyDecidedException when it was rejected, cancelled or delivered
     * @throws CashSessionNotOpenException when the actor has no open cash session
     * @throws RuntimeException the cashbox error {@code cash-expected-negative} when the session holds less cash than the amount
     * @throws com.confia.payments.domain.PostingAccountsIncompleteException when the map of the cash and bank accounts is incomplete
     */
    public CreditRefundView deliverCash(AuthenticatedActor actor, String requestId, String idempotencyKey, UUID refundId) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(refundId, "refundId");
        String hash = PaymentRequests.hash("credit-refund-deliver-cash", actor.accountId(), refundId);
        return deliver(actor, requestId, idempotencyKey, hash, refundId, PaymentMethod.CASH, null);
    }

    /**
     * Delivers a refund by bank transfer: whoever made it records the bank and the reference.
     *
     * @throws com.confia.payments.domain.InvalidPaymentsValueException when the bank or the reference is out of its bounds or the
     *         refund asked for cash
     */
    public CreditRefundView deliverTransfer(AuthenticatedActor actor, String requestId, String idempotencyKey, UUID refundId,
            String bankName, String reference) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(refundId, "refundId");
        TransferReference transfer = TransferReference.of(reference, bankName);
        String hash = PaymentRequests.hash("credit-refund-deliver-transfer", actor.accountId(), refundId, transfer.bankName(),
                transfer.reference());
        return deliver(actor, requestId, idempotencyKey, hash, refundId, PaymentMethod.BANK_TRANSFER, transfer);
    }

    private CreditRefundView deliver(AuthenticatedActor actor, String requestId, String idempotencyKey, String hash,
            UUID refundId, PaymentMethod method, TransferReference transfer) {
        UUID auditRequestId = PaymentRequests.requestId(Objects.requireNonNull(requestId, "requestId"));
        String key = PaymentRequests.key(idempotencyKey);
        InstitutionId institution = new InstitutionId(actor.institutionId());
        try {
            return attempt(actor, auditRequestId, institution, key, hash, refundId, method, transfer);
        } catch (RequestKeyTakenException lostTheRace) {
            try {
                return attempt(actor, auditRequestId, institution, key, hash, refundId, method, transfer);
            } catch (RequestKeyTakenException again) {
                throw new IdempotencyPayloadMismatchException();
            }
        }
    }

    private CreditRefundView attempt(AuthenticatedActor actor, UUID auditRequestId, InstitutionId institution, String key,
            String hash, UUID refundId, PaymentMethod method, TransferReference transfer) {
        return transactionRunner.execute(actor.securityContext(auditRequestId.toString()), () -> {
            Optional<CreditRefundView> replay = replay(institution, key, hash);
            if (replay.isPresent()) {
                return replay.get();
            }
            CreditRefundRequest request = refunds.findRequest(institution, refundId).orElseThrow(ResourceNotFoundException::new);
            // The route must be the one of the method the request asked for: refused before any lock.
            request.requireMethod(method);
            LedgerPostingApi.Actor ledgerActor = PaymentPoster.ledgerActor(actor, auditRequestId);
            CurrencyCode currency = request.amount().currency();
            // The lock comes before the second reading: what another delivery, a cancellation, an approval, a registration, a
            // credit application or a reversal committed while this waited is seen now.
            ledger.lockStudentAccounts(ledgerActor, List.of(new LedgerPostingApi.AccountKey(request.studentId(), currency)));
            Optional<CreditRefundView> underLock = replay(institution, key, hash);
            if (underLock.isPresent()) {
                return underLock.get();
            }
            Optional<CreditRefundDecision> decision = refunds.findDecision(institution, refundId);
            Optional<CreditRefundCancellation> cancellation = refunds.findCancellation(institution, refundId);
            Optional<CreditRefundDelivery> existing = refunds.findDelivery(institution, refundId);
            request.requireApprovedAndOpen(decision, cancellation, existing);
            PostingAccounts accounts = poster.accounts(institution);
            Instant now = clock.instant();
            UUID deliveryId = UUID.randomUUID();
            CreditRefundDelivery delivery;
            if (method == PaymentMethod.CASH) {
                CashRefunds.RefundOut out = cash.recordRefundOut(actor, auditRequestId, request.id(), request.amount())
                        .orElseThrow(CashSessionNotOpenException::new);
                UUID transactionId = post(ledgerActor, accounts, request, now);
                delivery = request.deliverCash(decision, cancellation, existing, deliveryId, transactionId, out.sessionId(),
                        out.movementId(), actor.accountId(), now, key, hash);
            } else {
                UUID transactionId = post(ledgerActor, accounts, request, now);
                delivery = request.deliverTransfer(decision, cancellation, existing, deliveryId, transactionId, transfer,
                        actor.accountId(), now, key, hash);
            }
            refunds.insertDelivery(institution, delivery);
            auditLogWriter.append(PaymentsAudit.creditRefunded(actor, auditRequestId, request, delivery));
            return views.of(institution,
                    new RefundFile(request, decision.orElse(null), cancellation.orElse(null), delivery), now);
        });
    }

    /**
     * Posts the REFUND: the receivable sub-account of the student is debited and the cash or bank account of the map is credited,
     * for the whole amount, dated the day of the delivery in the time zone of the institution.
     */
    private UUID post(LedgerPostingApi.Actor ledgerActor, PostingAccounts accounts, CreditRefundRequest request, Instant now) {
        LedgerPostingApi.Posted posted = ledger.postRefund(ledgerActor, new LedgerPostingApi.RefundPosting(
                PaymentRequests.dayOf(now), PaymentPoster.SOURCE_MODULE, request.id(), LEDGER_REASON,
                "payments:credit-refund:" + request.id(),
                List.of(new LedgerPostingApi.Line(accounts.receivableAccount(), request.studentId(),
                                LedgerPostingApi.Side.DEBIT, request.amount()),
                        new LedgerPostingApi.Line(accounts.debitFor(request.method()), null, LedgerPostingApi.Side.CREDIT,
                                request.amount()))));
        if (!posted.created()) {
            // A refund under this key exists but no delivery names it: the records disagree, and nothing is written.
            throw new IllegalStateException("the ledger already holds a refund that no delivery names");
        }
        return posted.transactionId();
    }

    /** The answer a delivery already written under this key gives: the same one, or a refusal when the key asked for another. */
    private Optional<CreditRefundView> replay(InstitutionId institution, String key, String hash) {
        Optional<CreditRefundDelivery> found = refunds.findDeliveryByKey(institution, key);
        if (found.isEmpty()) {
            return Optional.empty();
        }
        if (!found.get().answers(hash)) {
            throw new IdempotencyPayloadMismatchException();
        }
        RefundFile file = refunds.find(institution, found.get().requestId()).orElseThrow(ResourceNotFoundException::new);
        return Optional.of(views.of(institution, file, clock.instant()));
    }
}
