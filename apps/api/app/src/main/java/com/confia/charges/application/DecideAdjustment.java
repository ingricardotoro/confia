package com.confia.charges.application;

import com.confia.catalog.application.directory.PaymentConceptDirectory;
import com.confia.charges.application.api.ChargePayments;
import com.confia.charges.domain.AdjustableCharge;
import com.confia.charges.domain.AdjustmentDecision;
import com.confia.charges.domain.AdjustmentRequest;
import com.confia.charges.domain.ManualChargeReason;
import com.confia.charges.domain.PostingAccountMap;
import com.confia.charges.domain.PostingAccountsIncompleteException;
import com.confia.charges.domain.ResourceNotFoundException;
import com.confia.kernel.InstitutionId;
import com.confia.ledger.application.api.LedgerPostingApi;
import com.confia.shared.audit.AuditLogWriter;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.IdempotencyPayloadMismatchException;
import com.confia.shared.security.TransactionRunner;
import com.confia.students.application.directory.StudentDirectory;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * The decision on a request for an adjustment (docs/cortes/charges-adjustments.md): another person approves it, and then the ledger
 * posts an {@code ADJUSTMENT} that credits the receivable of the student, or rejects it with a reason and nothing happens to any
 * account. Each is ONE database transaction opened by the transactional component, so an approval is either complete (the ledger
 * transaction, the decision and the audit entry) or nothing happened. The charge is never edited (INV-47).
 *
 * <p>Approval, in the lock order of the accrual engine and of the void (the student sub-account first, ADR-0010): (1) the key is
 * looked up; (2) the request is read, so what is not in the institution of the actor is absent; (3) the one who requested it is
 * refused, before any lock; (4) the sub-account of the student is locked {@code FOR UPDATE}, so two approvals and a payment take turns
 * and the later one finds the earlier; (5) under the lock the key and the decision are read again and the rules of the domain run
 * (another person, nobody decided, within 72 hours, by the server clock); (6) the charge is read again with what is paid and
 * adjusted, and the amount must still be within what is outstanding; (7) the ledger posts the {@code ADJUSTMENT}, the decision that
 * names it is inserted and the audit entry is written. The database refuses a decision and a transaction that do not agree.
 *
 * <p>A rejection has no ledger to lock. A rejection and an approval that race on the same request resolve in the database: the decision
 * is unique per request, the one that commits second is rolled back whole and answers {@code adjustment-already-decided}.
 *
 * <p>The {@code Idempotency-Key} is stored permanently on the decision with the hash of what it asked, which includes the actor. The
 * rejection reason may name a person: it is stored only in the decision, and only its SHA-256 and its length reach the audit trail. The
 * body can run twice (retry on deadlock) and produces no effect outside the transaction.
 */
public final class DecideAdjustment {

    private static final String STAFF = "staff";
    private static final ZoneId INSTITUTION_ZONE = ZoneId.of("America/Tegucigalpa");

    private final TransactionRunner transactionRunner;
    private final AdjustmentRepository adjustments;
    private final ChargeRepository charges;
    private final ChargePayments payments;
    private final PostingAccountRepository postingAccounts;
    private final LedgerPostingApi ledger;
    private final AdjustmentViews views;
    private final AuditLogWriter auditLogWriter;
    private final Clock clock;

    public DecideAdjustment(TransactionRunner transactionRunner, AdjustmentRepository adjustments, ChargeRepository charges,
            ChargePayments payments, StudentDirectory students, PaymentConceptDirectory concepts,
            PostingAccountRepository postingAccounts, LedgerPostingApi ledger, AuditLogWriter auditLogWriter, Clock clock) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.adjustments = Objects.requireNonNull(adjustments, "adjustments");
        this.charges = Objects.requireNonNull(charges, "charges");
        this.payments = Objects.requireNonNull(payments, "payments");
        this.postingAccounts = Objects.requireNonNull(postingAccounts, "postingAccounts");
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.views = new AdjustmentViews(students, concepts, charges);
        this.auditLogWriter = Objects.requireNonNull(auditLogWriter, "auditLogWriter");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Approves the request: the ledger posts the adjustment.
     *
     * @throws com.confia.charges.domain.IdempotencyKeyRequiredException when the key is missing
     * @throws IdempotencyPayloadMismatchException when the key was used for another request
     * @throws ResourceNotFoundException when the request is not in the institution of the actor
     * @throws com.confia.charges.domain.SelfApprovalForbiddenException when the actor requested it
     * @throws com.confia.charges.domain.AdjustmentAlreadyDecidedException when it was approved or rejected before
     * @throws com.confia.charges.domain.ApprovalExpiredException when more than 72 hours passed since the request
     * @throws com.confia.charges.domain.ChargeNotAdjustableException when the charge was voided since the request
     * @throws com.confia.charges.domain.AdjustmentExceedsBalanceException when the amount now exceeds what is outstanding
     * @throws PostingAccountsIncompleteException when the map has no receivable or no adjustments account
     */
    public AdjustmentView approve(AuthenticatedActor actor, String requestId, String idempotencyKey, UUID adjustmentId) {
        Objects.requireNonNull(adjustmentId, "adjustmentId");
        String hash = ManualChargeSupport.hashOf("ada1", Objects.requireNonNull(actor, "actor").accountId().toString(),
                adjustmentId.toString());
        return decide(actor, requestId, idempotencyKey, hash, adjustmentId, null);
    }

    /**
     * Rejects the request with the reason, from 20 to 500 characters: nothing is posted.
     *
     * @throws com.confia.charges.domain.InvalidChargesValueException when the reason is out of its bounds
     * @throws com.confia.charges.domain.SelfApprovalForbiddenException when the actor requested it
     * @throws com.confia.charges.domain.AdjustmentAlreadyDecidedException when it was approved or rejected before
     * @throws com.confia.charges.domain.ApprovalExpiredException when more than 72 hours passed since the request
     */
    public AdjustmentView reject(AuthenticatedActor actor, String requestId, String idempotencyKey, UUID adjustmentId,
            String reason) {
        Objects.requireNonNull(adjustmentId, "adjustmentId");
        ManualChargeReason because = ManualChargeReason.of(reason);
        String hash = ManualChargeSupport.hashOf("adj1", Objects.requireNonNull(actor, "actor").accountId().toString(),
                adjustmentId.toString(), because.text());
        return decide(actor, requestId, idempotencyKey, hash, adjustmentId, because);
    }

    private AdjustmentView decide(AuthenticatedActor actor, String requestId, String idempotencyKey, String hash,
            UUID adjustmentId, ManualChargeReason rejection) {
        UUID auditRequestId = ChargesAudit.requestId(Objects.requireNonNull(requestId, "requestId"));
        String key = ManualChargeSupport.key(idempotencyKey);
        InstitutionId institution = new InstitutionId(actor.institutionId());
        try {
            return attempt(actor, auditRequestId, institution, key, hash, adjustmentId, rejection);
        } catch (AdjustmentRepository.RequestKeyTakenException lostTheRace) {
            // Another decision committed the same key first: the second pass finds it by key and answers a replay, or refuses it as
            // another request. A second loss is the same answer, never an internal error.
            try {
                return attempt(actor, auditRequestId, institution, key, hash, adjustmentId, rejection);
            } catch (AdjustmentRepository.RequestKeyTakenException again) {
                throw new IdempotencyPayloadMismatchException();
            }
        }
    }

    private AdjustmentView attempt(AuthenticatedActor actor, UUID auditRequestId, InstitutionId institution, String key,
            String hash, UUID adjustmentId, ManualChargeReason rejection) {
        return transactionRunner.execute(actor.securityContext(auditRequestId.toString()), () -> {
            Optional<AdjustmentDecision> replay = adjustments.findDecisionByKey(institution, key);
            if (replay.isPresent()) {
                return answerReplay(institution, replay.get(), hash);
            }
            AdjustmentRequest request = adjustments.findRequest(institution, adjustmentId)
                    .orElseThrow(ResourceNotFoundException::new);
            // The one check that needs no lock: whoever requested it does not even wait for the account of the student.
            request.requireNotRequester(actor.accountId());
            LedgerPostingApi.Actor ledgerActor = new LedgerPostingApi.Actor(institution.value(), actor.accountId(), STAFF,
                    auditRequestId);
            if (rejection == null) {
                // The lock comes before the second reading: what another approval or a payment committed while this one waited
                // is seen now.
                ledger.lockStudentAccounts(ledgerActor,
                        List.of(new LedgerPostingApi.AccountKey(request.studentId(), request.currency())));
                Optional<AdjustmentDecision> underLock = adjustments.findDecisionByKey(institution, key);
                if (underLock.isPresent()) {
                    return answerReplay(institution, underLock.get(), hash);
                }
            }
            Optional<AdjustmentDecision> existing = adjustments.findDecision(institution, adjustmentId);
            Instant now = clock.instant();
            AdjustmentDecision decision = rejection == null
                    ? approval(actor, institution, ledgerActor, request, existing, now, key, hash)
                    : request.reject(existing, UUID.randomUUID(), actor.accountId(), rejection, now, key, hash);
            adjustments.insertDecision(institution, decision);
            auditLogWriter.append(ChargesAudit.adjustmentDecided(actor, auditRequestId, request, decision));
            return views.of(institution, request, decision, now);
        });
    }

    /** Posts the adjustment in the ledger and returns the decision that names it; every rule of the domain ran first. */
    private AdjustmentDecision approval(AuthenticatedActor actor, InstitutionId institution, LedgerPostingApi.Actor ledgerActor,
            AdjustmentRequest request, Optional<AdjustmentDecision> existing, Instant now, String key, String hash) {
        request.requireDecidable(existing, actor.accountId(), now);
        ChargeRepository.ChargeForAdjustment found = charges.findAdjustable(institution, request.chargeId())
                .orElseThrow(ResourceNotFoundException::new);
        AdjustableCharge charge = found.charge();
        request.requireCoveredBy(charge, AdjustmentSupport.balanceOf(charges, payments, institution, charge));
        PostingAccountMap map = new PostingAccountMap(postingAccounts.list(institution));
        UUID receivable = map.receivable().orElseThrow(PostingAccountsIncompleteException::new);
        UUID adjustmentsAccount = map.adjustments().orElseThrow(PostingAccountsIncompleteException::new);
        LocalDate today = LocalDate.now(clock.withZone(INSTITUTION_ZONE));
        LocalDate effectiveOn = today.isBefore(found.periodStart()) ? found.periodStart() : today;
        UUID transactionId = ledger.postAdjustment(ledgerActor, new LedgerPostingApi.AdjustmentPosting(effectiveOn,
                ChargePostings.SOURCE_MODULE, request.id(), request.reason().text(), "charges:adjustment:" + request.id(),
                List.of(new LedgerPostingApi.Line(adjustmentsAccount, null, LedgerPostingApi.Side.DEBIT, request.amount()),
                        new LedgerPostingApi.Line(receivable, request.studentId(), LedgerPostingApi.Side.CREDIT,
                                request.amount())))).transactionId();
        return request.approve(existing, UUID.randomUUID(), actor.accountId(), now, transactionId, key, hash);
    }

    private AdjustmentView answerReplay(InstitutionId institution, AdjustmentDecision existing, String hash) {
        if (!existing.answers(hash)) {
            throw new IdempotencyPayloadMismatchException();
        }
        AdjustmentRequest request = adjustments.findRequest(institution, existing.requestId())
                .orElseThrow(ResourceNotFoundException::new);
        return views.of(institution, request, existing, clock.instant());
    }
}
