package com.confia.payments.application;

import com.confia.guardians.application.siblings.StudentSiblings;
import com.confia.kernel.CurrencyCode;
import com.confia.kernel.InstitutionId;
import com.confia.ledger.application.api.LedgerPostingApi;
import com.confia.payments.application.CreditRefundRepository.RefundFile;
import com.confia.payments.domain.CreditRefundCancellation;
import com.confia.payments.domain.CreditRefundDecision;
import com.confia.payments.domain.CreditRefundDelivery;
import com.confia.payments.domain.CreditRefundPlan;
import com.confia.payments.domain.CreditRefundRequest;
import com.confia.payments.domain.NotAGuardianOfStudentException;
import com.confia.payments.domain.RefundReason;
import com.confia.payments.domain.ResourceNotFoundException;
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
 * The decisions on a request to refund credit (docs/cortes/payments-credit-refund.md): another person approves it, and then in ONE
 * database transaction the amount is RESERVED from the payments of the student, oldest first, through lines that name them; or
 * rejects it with a reason and nothing is reserved; or, once approved and before it is delivered, cancels it with a reason and the
 * reservation is released. Neither writes an entry in the ledger nor touches the cash: that is the delivery. Either the decision is
 * complete or nothing happened. The payments are never edited.
 *
 * <p>Approval and cancellation, in the lock order of the whole financial flow (the student sub-account first, ADR-0010): (1) the key
 * is looked up; (2) the request is read, so what is not in the institution of the actor is absent; (3) for the approval, the one who
 * requested it is refused, before any lock; (4) the sub-account of the student is locked {@code FOR UPDATE}, so an approval, a
 * registration, a credit application, a transfer, a delivery, a void and a reversal of the student take turns; (5) under the lock
 * the key is read again and the rules of the domain run (another person, nobody decided, within 72 hours by the server clock; or
 * approved and neither cancelled nor delivered); (6) for the approval, the student still exists, the guardian still has a current
 * link and the plan is made again over the credit that nothing reserves, so a payment reversed, a credit applied or transferred, or
 * another refund approved since the request is seen now; (7) the records and the audit entry are inserted. The database repeats the
 * rules in triggers.
 *
 * <p>A rejection has no account to lock. A rejection and an approval that race on the same request resolve in the database: the
 * decision is unique per request, the one that commits second is rolled back whole and answers {@code
 * credit-refund-already-decided}. The typed reasons live in the records; only their SHA-256 reaches the audit trail. The body can run
 * twice (retry on deadlock) and produces no effect outside the transaction.
 */
public final class DecideCreditRefund {

    private enum Kind { APPROVE, REJECT, CANCEL }

    private final TransactionRunner transactionRunner;
    private final StudentDirectory students;
    private final StudentSiblings guardianLinks;
    private final CreditRefundRepository refunds;
    private final LedgerPostingApi ledger;
    private final RefundPlanner planner;
    private final CreditRefundViews views;
    private final AuditLogWriter auditLogWriter;
    private final Clock clock;

    public DecideCreditRefund(TransactionRunner transactionRunner, StudentDirectory students, StudentSiblings guardianLinks,
            CreditRefundRepository refunds, CreditApplicationRepository sources, LedgerPostingApi ledger,
            AuditLogWriter auditLogWriter, Clock clock) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.students = Objects.requireNonNull(students, "students");
        this.guardianLinks = Objects.requireNonNull(guardianLinks, "guardianLinks");
        this.refunds = Objects.requireNonNull(refunds, "refunds");
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.planner = new RefundPlanner(sources);
        this.views = new CreditRefundViews(students, refunds);
        this.auditLogWriter = Objects.requireNonNull(auditLogWriter, "auditLogWriter");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Approves the request: the amount is reserved from the payments of the student.
     *
     * @throws com.confia.payments.domain.IdempotencyKeyRequiredException when the key is missing
     * @throws IdempotencyPayloadMismatchException when the key was used for another request
     * @throws ResourceNotFoundException when the request is not in the institution of the actor
     * @throws com.confia.payments.domain.SelfApprovalForbiddenException when the actor requested it
     * @throws com.confia.payments.domain.CreditRefundAlreadyDecidedException when it was approved or rejected before
     * @throws com.confia.payments.domain.ApprovalExpiredException when more than 72 hours passed since the request
     * @throws NotAGuardianOfStudentException when the guardian no longer has a current link with the student
     * @throws com.confia.payments.domain.RefundExceedsAvailableException when the credit that nothing reserves no longer covers the
     *         amount
     */
    public CreditRefundView approve(AuthenticatedActor actor, String requestId, String idempotencyKey, UUID refundId) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(refundId, "refundId");
        String hash = PaymentRequests.hash("credit-refund-approve", actor.accountId(), refundId);
        return decide(actor, requestId, idempotencyKey, hash, refundId, Kind.APPROVE, null);
    }

    /**
     * Rejects the request with the reason, from 20 to 500 characters: nothing is reserved.
     *
     * @throws com.confia.payments.domain.InvalidPaymentsValueException when the reason is out of its bounds
     */
    public CreditRefundView reject(AuthenticatedActor actor, String requestId, String idempotencyKey, UUID refundId,
            String reason) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(refundId, "refundId");
        RefundReason because = RefundReason.of(reason);
        String hash = PaymentRequests.hash("credit-refund-reject", actor.accountId(), refundId, because.text());
        return decide(actor, requestId, idempotencyKey, hash, refundId, Kind.REJECT, because);
    }

    /**
     * Cancels an approved refund that was not delivered, with the reason, from 20 to 500 characters: the reservation is released.
     *
     * @throws com.confia.payments.domain.InvalidPaymentsValueException when the reason is out of its bounds
     * @throws com.confia.payments.domain.CreditRefundNotApprovedException when nobody approved it yet
     * @throws com.confia.payments.domain.CreditRefundAlreadyDecidedException when it was rejected, cancelled or delivered
     */
    public CreditRefundView cancel(AuthenticatedActor actor, String requestId, String idempotencyKey, UUID refundId,
            String reason) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(refundId, "refundId");
        RefundReason because = RefundReason.of(reason);
        String hash = PaymentRequests.hash("credit-refund-cancel", actor.accountId(), refundId, because.text());
        return decide(actor, requestId, idempotencyKey, hash, refundId, Kind.CANCEL, because);
    }

    private CreditRefundView decide(AuthenticatedActor actor, String requestId, String idempotencyKey, String hash,
            UUID refundId, Kind kind, RefundReason reason) {
        UUID auditRequestId = PaymentRequests.requestId(Objects.requireNonNull(requestId, "requestId"));
        String key = PaymentRequests.key(idempotencyKey);
        InstitutionId institution = new InstitutionId(actor.institutionId());
        try {
            return attempt(actor, auditRequestId, institution, key, hash, refundId, kind, reason);
        } catch (RequestKeyTakenException lostTheRace) {
            try {
                return attempt(actor, auditRequestId, institution, key, hash, refundId, kind, reason);
            } catch (RequestKeyTakenException again) {
                throw new IdempotencyPayloadMismatchException();
            }
        }
    }

    private CreditRefundView attempt(AuthenticatedActor actor, UUID auditRequestId, InstitutionId institution, String key,
            String hash, UUID refundId, Kind kind, RefundReason reason) {
        return transactionRunner.execute(actor.securityContext(auditRequestId.toString()), () -> {
            Optional<CreditRefundView> replay = replay(institution, key, hash, kind);
            if (replay.isPresent()) {
                return replay.get();
            }
            CreditRefundRequest request = refunds.findRequest(institution, refundId).orElseThrow(ResourceNotFoundException::new);
            if (kind != Kind.CANCEL) {
                // The one check that needs no lock: whoever requested it does not even wait for the account of the student.
                request.requireNotRequester(actor.accountId());
            }
            LedgerPostingApi.Actor ledgerActor = PaymentPoster.ledgerActor(actor, auditRequestId);
            if (kind != Kind.REJECT) {
                // The lock comes before the second reading: what another approval, a registration, a credit application, a
                // transfer, a delivery, a void or a reversal committed while this waited is seen now.
                CurrencyCode currency = request.amount().currency();
                ledger.lockStudentAccounts(ledgerActor,
                        List.of(new LedgerPostingApi.AccountKey(request.studentId(), currency)));
                Optional<CreditRefundView> underLock = replay(institution, key, hash, kind);
                if (underLock.isPresent()) {
                    return underLock.get();
                }
            }
            Instant now = clock.instant();
            Optional<CreditRefundDecision> decision = refunds.findDecision(institution, refundId);
            Optional<CreditRefundCancellation> cancellation = refunds.findCancellation(institution, refundId);
            Optional<CreditRefundDelivery> delivery = refunds.findDelivery(institution, refundId);
            return switch (kind) {
                case REJECT -> rejection(actor, auditRequestId, institution, request, decision, reason, now, key, hash);
                case APPROVE -> approval(actor, auditRequestId, institution, request, decision, now, key, hash);
                case CANCEL -> cancellation(actor, auditRequestId, institution, request, decision, cancellation, delivery,
                        reason, now, key, hash);
            };
        });
    }

    private CreditRefundView rejection(AuthenticatedActor actor, UUID auditRequestId, InstitutionId institution,
            CreditRefundRequest request, Optional<CreditRefundDecision> existing, RefundReason reason, Instant now, String key,
            String hash) {
        CreditRefundDecision decision = request.reject(existing, UUID.randomUUID(), actor.accountId(), reason, now, key, hash);
        refunds.insertDecision(institution, decision);
        auditLogWriter.append(PaymentsAudit.creditRefundRejected(actor, auditRequestId, request, decision));
        return views.of(institution, new RefundFile(request, decision, null, null), now);
    }

    /** Reserves the amount: the decision first, then one line per payment; every rule ran first. */
    private CreditRefundView approval(AuthenticatedActor actor, UUID auditRequestId, InstitutionId institution,
            CreditRefundRequest request, Optional<CreditRefundDecision> existing, Instant now, String key, String hash) {
        request.requireDecidable(existing, actor.accountId(), now);
        students.find(institution, request.studentId()).orElseThrow(ResourceNotFoundException::new);
        if (!guardianLinks.hasCurrentLink(institution, request.guardianId(), request.studentId())) {
            throw new NotAGuardianOfStudentException();
        }
        CreditRefundPlan plan = planner.plan(institution, request.studentId(), request.amount());
        CreditRefundDecision decision = request.approve(existing, UUID.randomUUID(), actor.accountId(), now, key, hash);
        refunds.insertDecision(institution, decision);
        int position = 0;
        for (var line : plan.lines()) {
            refunds.insertLine(institution, decision.id(), line, ++position);
        }
        auditLogWriter.append(PaymentsAudit.creditRefundApproved(actor, auditRequestId, request, decision, plan));
        return views.of(institution, new RefundFile(request, decision, null, null), now);
    }

    private CreditRefundView cancellation(AuthenticatedActor actor, UUID auditRequestId, InstitutionId institution,
            CreditRefundRequest request, Optional<CreditRefundDecision> decision,
            Optional<CreditRefundCancellation> existing, Optional<CreditRefundDelivery> delivery, RefundReason reason,
            Instant now, String key, String hash) {
        CreditRefundCancellation cancellation = request.cancel(decision, existing, delivery, UUID.randomUUID(),
                actor.accountId(), reason, now, key, hash);
        refunds.insertCancellation(institution, cancellation);
        auditLogWriter.append(PaymentsAudit.creditRefundCancelled(actor, auditRequestId, request, cancellation));
        return views.of(institution, new RefundFile(request, decision.orElse(null), cancellation, null), now);
    }

    /** The answer a record already written under this key gives: the same one, or a refusal when the key asked for another. */
    private Optional<CreditRefundView> replay(InstitutionId institution, String key, String hash, Kind kind) {
        UUID requestId;
        if (kind == Kind.CANCEL) {
            Optional<CreditRefundCancellation> found = refunds.findCancellationByKey(institution, key);
            if (found.isEmpty()) {
                return Optional.empty();
            }
            if (!found.get().answers(hash)) {
                throw new IdempotencyPayloadMismatchException();
            }
            requestId = found.get().requestId();
        } else {
            Optional<CreditRefundDecision> found = refunds.findDecisionByKey(institution, key);
            if (found.isEmpty()) {
                return Optional.empty();
            }
            if (!found.get().answers(hash)) {
                throw new IdempotencyPayloadMismatchException();
            }
            requestId = found.get().requestId();
        }
        RefundFile file = refunds.find(institution, requestId).orElseThrow(ResourceNotFoundException::new);
        return Optional.of(views.of(institution, file, clock.instant()));
    }
}
