package com.confia.payments.application;

import com.confia.charges.application.api.PayableCharges;
import com.confia.guardians.application.siblings.StudentSiblings;
import com.confia.kernel.CurrencyCode;
import com.confia.kernel.InstitutionId;
import com.confia.ledger.application.api.LedgerPostingApi;
import com.confia.payments.domain.CreditTransferDecision;
import com.confia.payments.domain.CreditTransferPlan;
import com.confia.payments.domain.CreditTransferRequest;
import com.confia.payments.domain.NotASiblingException;
import com.confia.payments.domain.PaymentAllocation;
import com.confia.payments.domain.PostingAccountsIncompleteException;
import com.confia.payments.domain.ResourceNotFoundException;
import com.confia.payments.domain.TransferReason;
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
 * The decision on a request to transfer credit to a sibling (docs/cortes/payments-credit-transfer.md): another person approves it, and
 * then in ONE database transaction the ledger posts the {@code CREDIT_TRANSFER} that debits the receivable sub-account of the source
 * student and credits the one of the sibling, the allocations of payments of the source to the open charges of the sibling are written,
 * and the decision that names the posting and the lines that name the allocations are inserted; or rejects it with a reason and nothing
 * happens to any account. Either the approval is complete or nothing happened. The payments and the charges are never edited.
 *
 * <p>Approval, in the lock order of the whole financial flow (the student sub-accounts first, in the order student and currency,
 * ADR-0010): (1) the key is looked up; (2) the request is read, so what is not in the institution of the actor is absent; (3) the one
 * who requested it is refused, before any lock; (4) the sub-accounts of BOTH students are locked {@code FOR UPDATE}, so an approval,
 * a registration, a credit application, a void and a reversal of either student take turns; (5) under the lock the key is read again
 * and the rules of the domain run (another person, nobody decided, within 72 hours by the server clock); (6) the students still exist
 * and are still siblings, and the plan is made again over the credit of the source and the open charges of the sibling, so a link
 * that ended, a payment reversed or applied, or a charge voided since the request is seen now; (7) the ledger posts, dated the day of
 * the approval in America/Tegucigalpa; (8) the decision, the allocations and their lines are inserted and the audit entry is written.
 * The database repeats the rules in triggers.
 *
 * <p>A rejection has no ledger to lock. A rejection and an approval that race on the same request resolve in the database: the decision
 * is unique per request, the one that commits second is rolled back whole and answers {@code credit-transfer-already-decided}. The
 * ledger keeps a fixed sentence as the reason; the typed reason lives in the request and in the rejection, and only its SHA-256
 * reaches the audit trail. The body can run twice (retry on deadlock) and produces no effect outside the transaction.
 */
public final class DecideCreditTransfer {

    /** The reason the ledger keeps for the transfer: the free text may name a person and lives only in the request of payments. */
    static final String LEDGER_REASON = "Credit transferred: see payments_credit_transfer";

    private final TransactionRunner transactionRunner;
    private final StudentDirectory students;
    private final StudentSiblings siblings;
    private final CreditTransferRepository transfers;
    private final PaymentAllocationRepository allocations;
    private final PayableCharges charges;
    private final LedgerPostingApi ledger;
    private final TransferPlanner planner;
    private final CreditTransferViews views;
    private final AuditLogWriter auditLogWriter;
    private final Clock clock;

    public DecideCreditTransfer(TransactionRunner transactionRunner, StudentDirectory students, StudentSiblings siblings,
            CreditTransferRepository transfers, CreditApplicationRepository sources, PaymentAllocationRepository allocations,
            PayableCharges charges, LedgerPostingApi ledger, AuditLogWriter auditLogWriter, Clock clock) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.students = Objects.requireNonNull(students, "students");
        this.siblings = Objects.requireNonNull(siblings, "siblings");
        this.transfers = Objects.requireNonNull(transfers, "transfers");
        this.allocations = Objects.requireNonNull(allocations, "allocations");
        this.charges = Objects.requireNonNull(charges, "charges");
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.planner = new TransferPlanner(sources, allocations, charges);
        this.views = new CreditTransferViews(students, charges, transfers);
        this.auditLogWriter = Objects.requireNonNull(auditLogWriter, "auditLogWriter");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Approves the request: the ledger posts the transfer and the amount is applied to the open charges of the sibling.
     *
     * @throws com.confia.payments.domain.IdempotencyKeyRequiredException when the key is missing
     * @throws IdempotencyPayloadMismatchException when the key was used for another request
     * @throws ResourceNotFoundException when the request is not in the institution of the actor
     * @throws com.confia.payments.domain.SelfApprovalForbiddenException when the actor requested it
     * @throws com.confia.payments.domain.CreditTransferAlreadyDecidedException when it was approved or rejected before
     * @throws com.confia.payments.domain.ApprovalExpiredException when more than 72 hours passed since the request
     * @throws NotASiblingException when the students no longer share a guardian with a current link
     * @throws com.confia.payments.domain.TransferExceedsAvailableException when the credit of the source or the debt of the sibling
     *         no longer covers the amount
     */
    public CreditTransferView approve(AuthenticatedActor actor, String requestId, String idempotencyKey, UUID transferId) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(transferId, "transferId");
        String hash = PaymentRequests.hash("credit-transfer-approve", actor.accountId(), transferId);
        return decide(actor, requestId, idempotencyKey, hash, transferId, null);
    }

    /**
     * Rejects the request with the reason, from 20 to 500 characters: nothing is posted and nothing is allocated.
     *
     * @throws com.confia.payments.domain.InvalidPaymentsValueException when the reason is out of its bounds
     */
    public CreditTransferView reject(AuthenticatedActor actor, String requestId, String idempotencyKey, UUID transferId,
            String reason) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(transferId, "transferId");
        TransferReason because = TransferReason.of(reason);
        String hash = PaymentRequests.hash("credit-transfer-reject", actor.accountId(), transferId, because.text());
        return decide(actor, requestId, idempotencyKey, hash, transferId, because);
    }

    private CreditTransferView decide(AuthenticatedActor actor, String requestId, String idempotencyKey, String hash,
            UUID transferId, TransferReason rejection) {
        UUID auditRequestId = PaymentRequests.requestId(Objects.requireNonNull(requestId, "requestId"));
        String key = PaymentRequests.key(idempotencyKey);
        InstitutionId institution = new InstitutionId(actor.institutionId());
        try {
            return attempt(actor, auditRequestId, institution, key, hash, transferId, rejection);
        } catch (RequestKeyTakenException lostTheRace) {
            try {
                return attempt(actor, auditRequestId, institution, key, hash, transferId, rejection);
            } catch (RequestKeyTakenException again) {
                throw new IdempotencyPayloadMismatchException();
            }
        }
    }

    private CreditTransferView attempt(AuthenticatedActor actor, UUID auditRequestId, InstitutionId institution, String key,
            String hash, UUID transferId, TransferReason rejection) {
        return transactionRunner.execute(actor.securityContext(auditRequestId.toString()), () -> {
            Optional<CreditTransferDecision> replay = transfers.findDecisionByKey(institution, key);
            if (replay.isPresent()) {
                return answerReplay(institution, replay.get(), hash);
            }
            CreditTransferRequest request = transfers.findRequest(institution, transferId)
                    .orElseThrow(ResourceNotFoundException::new);
            // The one check that needs no lock: whoever requested it does not even wait for the accounts of the students.
            request.requireNotRequester(actor.accountId());
            LedgerPostingApi.Actor ledgerActor = PaymentPoster.ledgerActor(actor, auditRequestId);
            if (rejection == null) {
                // The locks come before the second reading: what another approval, a registration, a credit application, a void
                // or a reversal committed while this waited is seen now. The ledger takes them in the order student, currency.
                CurrencyCode currency = request.amount().currency();
                ledger.lockStudentAccounts(ledgerActor, List.of(new LedgerPostingApi.AccountKey(request.fromStudentId(), currency),
                        new LedgerPostingApi.AccountKey(request.toStudentId(), currency)));
                Optional<CreditTransferDecision> underLock = transfers.findDecisionByKey(institution, key);
                if (underLock.isPresent()) {
                    return answerReplay(institution, underLock.get(), hash);
                }
            }
            Optional<CreditTransferDecision> existing = transfers.findDecision(institution, transferId);
            Instant now = clock.instant();
            if (rejection != null) {
                CreditTransferDecision decision = request.reject(existing, UUID.randomUUID(), actor.accountId(), rejection, now,
                        key, hash);
                transfers.insertDecision(institution, decision);
                auditLogWriter.append(PaymentsAudit.creditTransferRejected(actor, auditRequestId, request, decision));
                return views.of(institution, request, decision, now);
            }
            return approval(actor, auditRequestId, institution, ledgerActor, request, existing, now, key, hash);
        });
    }

    /** Posts the transfer, inserts the decision that names it, the allocations and their lines; every rule ran first. */
    private CreditTransferView approval(AuthenticatedActor actor, UUID auditRequestId, InstitutionId institution,
            LedgerPostingApi.Actor ledgerActor, CreditTransferRequest request, Optional<CreditTransferDecision> existing,
            Instant now, String key, String hash) {
        request.requireDecidable(existing, actor.accountId(), now);
        students.find(institution, request.fromStudentId()).orElseThrow(ResourceNotFoundException::new);
        students.find(institution, request.toStudentId()).orElseThrow(ResourceNotFoundException::new);
        if (!siblings.areSiblings(institution, request.fromStudentId(), request.toStudentId())) {
            throw new NotASiblingException();
        }
        CreditTransferPlan plan = planner.plan(institution, request.fromStudentId(), request.toStudentId(), request.amount());
        UUID receivable = charges.receivableAccount(institution).orElseThrow(PostingAccountsIncompleteException::new);
        LocalDate today = PaymentRequests.today(clock);
        LedgerPostingApi.Posted posted = ledger.postCreditTransfer(ledgerActor, new LedgerPostingApi.CreditTransferPosting(today,
                PaymentPoster.SOURCE_MODULE, request.id(), LEDGER_REASON, "payments:credit-transfer:" + request.id(),
                List.of(new LedgerPostingApi.Line(receivable, request.fromStudentId(), LedgerPostingApi.Side.DEBIT,
                                request.amount()),
                        new LedgerPostingApi.Line(receivable, request.toStudentId(), LedgerPostingApi.Side.CREDIT,
                                request.amount()))));
        if (!posted.created()) {
            // A transfer under this key exists but no decision names it: the records disagree, and nothing is written.
            throw new IllegalStateException("the ledger already holds a transfer that no decision names");
        }
        CreditTransferDecision decision = request.approve(existing, UUID.randomUUID(), actor.accountId(), now,
                posted.transactionId(), key, hash);
        transfers.insertDecision(institution, decision);
        int position = 0;
        for (PaymentAllocation allocation : plan.allocations(now)) {
            allocations.insert(institution, allocation);
            transfers.link(institution, decision.id(), allocation.id(), ++position);
        }
        auditLogWriter.append(PaymentsAudit.creditTransferred(actor, auditRequestId, request, decision, plan));
        return views.of(institution, request, decision, now);
    }

    private CreditTransferView answerReplay(InstitutionId institution, CreditTransferDecision existing, String hash) {
        if (!existing.answers(hash)) {
            throw new IdempotencyPayloadMismatchException();
        }
        CreditTransferRequest request = transfers.findRequest(institution, existing.requestId())
                .orElseThrow(ResourceNotFoundException::new);
        return views.of(institution, request, existing, clock.instant());
    }
}
