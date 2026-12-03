package com.confia.charges.application;

import com.confia.catalog.application.directory.PaymentConceptDirectory;
import com.confia.catalog.application.directory.PricingDirectory;
import com.confia.charges.domain.ChargeTax;
import com.confia.charges.domain.InactiveReferenceException;
import com.confia.charges.domain.ManualChargeDecision;
import com.confia.charges.domain.ManualChargeReason;
import com.confia.charges.domain.ManualChargeRequest;
import com.confia.charges.domain.ManualChargeTaxUnavailableException;
import com.confia.charges.domain.ManualChargeTermsChangedException;
import com.confia.charges.domain.PostingAccountMap;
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
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * The decision on a request for a manual charge (docs/cortes/charges-manual-charges.md): another person approves it, and then the
 * charge exists and the account of the student owes it, or rejects it with a reason, and nothing happens to any account. Each is ONE
 * database transaction opened by the transactional component, so an approval is either complete (the ledger transaction, the {@code
 * MANUAL} charge, the decision and the audit entry) or nothing happened.
 *
 * <p>Approval, in the lock order of the accrual engine and of the void (the student sub-account first, ADR-0010): (1) the key is looked
 * up; (2) the request is read, so what is not in the institution of the actor is absent; (3) the sub-account of the student is locked
 * {@code FOR UPDATE}, so two approvals of the same request take turns and the second finds the first; (4) under the lock, the key and
 * the decision are read again and the rules of the domain run (another person, nobody decided, within 72 hours); (5) the tax is
 * computed again with the rate in force for the month and must be the one the request showed (409 {@code manual-charge-terms-changed}
 * otherwise); (6) the ledger posts the charge with the entries every charge has, the {@code MANUAL} charge is inserted and the
 * decision that names it; (7) the audit entry is written. The database refuses a charge and a decision that do not agree.
 *
 * <p>A rejection has no ledger to lock. A rejection and an approval that race on the same request resolve in the database: the decision
 * is unique per request, the one that commits second is rolled back whole and answers {@code manual-charge-already-decided}.
 *
 * <p>The {@code Idempotency-Key} is stored permanently on the decision with the hash of what it asked, which includes the actor. The
 * rejection reason may name a person: it is stored only in the decision, and only its SHA-256 and its length reach the audit trail.
 * The body can run twice (retry on deadlock) and produces no effect outside the transaction.
 */
public final class DecideManualCharge {

    private static final String STAFF = "staff";

    private final TransactionRunner transactionRunner;
    private final ManualChargeRepository manualCharges;
    private final PricingDirectory pricing;
    private final PostingAccountRepository postingAccounts;
    private final LedgerPostingApi ledger;
    private final ManualChargeViews views;
    private final AuditLogWriter auditLogWriter;
    private final Clock clock;

    public DecideManualCharge(TransactionRunner transactionRunner, ManualChargeRepository manualCharges,
            StudentDirectory students, PaymentConceptDirectory concepts, PricingDirectory pricing,
            PostingAccountRepository postingAccounts, LedgerPostingApi ledger, AuditLogWriter auditLogWriter, Clock clock) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.manualCharges = Objects.requireNonNull(manualCharges, "manualCharges");
        this.pricing = Objects.requireNonNull(pricing, "pricing");
        this.postingAccounts = Objects.requireNonNull(postingAccounts, "postingAccounts");
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.views = new ManualChargeViews(students, concepts);
        this.auditLogWriter = Objects.requireNonNull(auditLogWriter, "auditLogWriter");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Approves the request: the charge is posted and created.
     *
     * @throws com.confia.charges.domain.IdempotencyKeyRequiredException when the key is missing
     * @throws IdempotencyPayloadMismatchException when the key was used for another request
     * @throws ResourceNotFoundException when the request is not in the institution of the actor
     * @throws com.confia.charges.domain.SelfApprovalForbiddenException when the actor requested it
     * @throws com.confia.charges.domain.ManualChargeAlreadyDecidedException when it was approved or rejected before
     * @throws com.confia.charges.domain.ApprovalExpiredException when more than 72 hours passed since the request
     * @throws ManualChargeTermsChangedException when the tax or the category of the concept changed since the request
     * @throws InactiveReferenceException when the concept was deactivated since the request
     * @throws com.confia.charges.domain.PostingAccountsIncompleteException when the map of accounts cannot post the charge
     */
    public ManualChargeView approve(AuthenticatedActor actor, String requestId, String idempotencyKey, UUID manualChargeId) {
        Objects.requireNonNull(manualChargeId, "manualChargeId");
        String hash = ManualChargeSupport.hashOf("mca1", Objects.requireNonNull(actor, "actor").accountId().toString(),
                manualChargeId.toString());
        return decide(actor, requestId, idempotencyKey, hash, manualChargeId, null);
    }

    /**
     * Rejects the request with the reason, from 20 to 500 characters: nothing is posted.
     *
     * @throws com.confia.charges.domain.InvalidChargesValueException when the reason is out of its bounds
     * @throws com.confia.charges.domain.SelfApprovalForbiddenException when the actor requested it
     * @throws com.confia.charges.domain.ManualChargeAlreadyDecidedException when it was approved or rejected before
     * @throws com.confia.charges.domain.ApprovalExpiredException when more than 72 hours passed since the request
     */
    public ManualChargeView reject(AuthenticatedActor actor, String requestId, String idempotencyKey, UUID manualChargeId,
            String reason) {
        Objects.requireNonNull(manualChargeId, "manualChargeId");
        ManualChargeReason because = ManualChargeReason.of(reason);
        String hash = ManualChargeSupport.hashOf("mcj1", Objects.requireNonNull(actor, "actor").accountId().toString(),
                manualChargeId.toString(), because.text());
        return decide(actor, requestId, idempotencyKey, hash, manualChargeId, because);
    }

    private ManualChargeView decide(AuthenticatedActor actor, String requestId, String idempotencyKey, String hash,
            UUID manualChargeId, ManualChargeReason rejection) {
        UUID auditRequestId = ChargesAudit.requestId(Objects.requireNonNull(requestId, "requestId"));
        String key = ManualChargeSupport.key(idempotencyKey);
        InstitutionId institution = new InstitutionId(actor.institutionId());
        try {
            return attempt(actor, auditRequestId, institution, key, hash, manualChargeId, rejection);
        } catch (ManualChargeRepository.RequestKeyTakenException lostTheRace) {
            // Another decision committed the same key first: the second pass finds it by key and answers a replay, or refuses it as
            // another request. A second loss is the same answer, never an internal error.
            try {
                return attempt(actor, auditRequestId, institution, key, hash, manualChargeId, rejection);
            } catch (ManualChargeRepository.RequestKeyTakenException again) {
                throw new IdempotencyPayloadMismatchException();
            }
        }
    }

    private ManualChargeView attempt(AuthenticatedActor actor, UUID auditRequestId, InstitutionId institution, String key,
            String hash, UUID manualChargeId, ManualChargeReason rejection) {
        return transactionRunner.execute(actor.securityContext(auditRequestId.toString()), () -> {
            Optional<ManualChargeDecision> replay = manualCharges.findDecisionByKey(institution, key);
            if (replay.isPresent()) {
                return answerReplay(institution, replay.get(), hash);
            }
            ManualChargeRequest request = manualCharges.findRequest(institution, manualChargeId)
                    .orElseThrow(ResourceNotFoundException::new);
            LedgerPostingApi.Actor ledgerActor = new LedgerPostingApi.Actor(institution.value(), actor.accountId(), STAFF,
                    auditRequestId);
            if (rejection == null) {
                // The lock comes before the second reading: what another approval committed while this one waited is seen now.
                ledger.lockStudentAccounts(ledgerActor,
                        List.of(new LedgerPostingApi.AccountKey(request.studentId(), request.currency())));
                Optional<ManualChargeDecision> underLock = manualCharges.findDecisionByKey(institution, key);
                if (underLock.isPresent()) {
                    return answerReplay(institution, underLock.get(), hash);
                }
            }
            Optional<ManualChargeDecision> existing = manualCharges.findDecision(institution, manualChargeId);
            Instant now = clock.instant();
            ManualChargeDecision decision = rejection == null
                    ? approval(actor, institution, ledgerActor, request, existing, now, key, hash)
                    : request.reject(existing, UUID.randomUUID(), actor.accountId(), rejection, now, key, hash);
            manualCharges.insertDecision(institution, decision);
            auditLogWriter.append(ChargesAudit.manualChargeDecided(actor, auditRequestId, request, decision));
            return views.of(institution, request, decision, now);
        });
    }

    /** Posts the charge in the ledger, inserts it, and returns the decision that names it; every rule of the domain ran first. */
    private ManualChargeDecision approval(AuthenticatedActor actor, InstitutionId institution,
            LedgerPostingApi.Actor ledgerActor, ManualChargeRequest request, Optional<ManualChargeDecision> existing,
            Instant now, String key, String hash) {
        request.requireDecidable(existing, actor.accountId(), now);
        // Locked FOR SHARE until the end of the transaction, so the rate cannot change between this read and the insert of the charge.
        PricingDirectory.ConceptTerms concept = pricing.concept(institution, request.paymentConceptId(), true)
                .orElseThrow(ResourceNotFoundException::new);
        if (!concept.active()) {
            throw new InactiveReferenceException();
        }
        ChargeTax current;
        try {
            current = ManualChargeSupport.taxOf(pricing, institution, concept, request.period().start(),
                    request.amounts().base(), true);
        } catch (ManualChargeTaxUnavailableException unavailable) {
            // A rate that cannot be applied any more is a change of the terms that were shown to the requester.
            throw new ManualChargeTermsChangedException();
        }
        request.requireTermsOf(current, concept.category());
        PostingAccountMap map = ManualChargeSupport.completeMap(postingAccounts, institution, request.conceptCategory(),
                request.tax().taxable());
        UUID chargeId = UUID.randomUUID();
        UUID transactionId = ledger.postCharge(ledgerActor, ChargePostings.of(map, request.studentId(),
                request.conceptCategory(), request.amounts(), request.period().start(), chargeId,
                "charges:manual:" + chargeId)).transactionId();
        manualCharges.insertCharge(institution, chargeId, request, transactionId, actor.accountId());
        return request.approve(existing, UUID.randomUUID(), actor.accountId(), now, chargeId, key, hash);
    }

    private ManualChargeView answerReplay(InstitutionId institution, ManualChargeDecision existing, String hash) {
        if (!existing.answers(hash)) {
            throw new IdempotencyPayloadMismatchException();
        }
        ManualChargeRequest request = manualCharges.findRequest(institution, existing.requestId())
                .orElseThrow(ResourceNotFoundException::new);
        return views.of(institution, request, existing, clock.instant());
    }
}
