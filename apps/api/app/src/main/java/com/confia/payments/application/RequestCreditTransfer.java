package com.confia.payments.application;

import com.confia.charges.application.api.PayableCharges;
import com.confia.guardians.application.siblings.StudentSiblings;
import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import com.confia.payments.domain.CreditTransferDecision;
import com.confia.payments.domain.CreditTransferRequest;
import com.confia.payments.domain.NotASiblingException;
import com.confia.payments.domain.PaymentAmounts;
import com.confia.payments.domain.ResourceNotFoundException;
import com.confia.payments.domain.TransferReason;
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
 * The request to transfer part or all of the credit balance of a student to a sibling, to pay the debt of the sibling
 * (docs/cortes/payments-credit-transfer.md): the two students, an amount and a reason, which another person approves before anything
 * touches the ledger, the payments or the charges. The request writes NOTHING in the ledger or in the allocations: it is a record, with
 * the request key and the audit entry, all in ONE database transaction opened by the transactional component. The two students must
 * exist in the institution and share a guardian with a current link (the lookup {@code guardians} publishes), and the amount must fit
 * the credit of the source and the debt of the sibling; the approval checks it all again under the locks.
 *
 * <p>The {@code Idempotency-Key} is stored permanently on the request with the hash of what it asked, which includes the actor. The
 * reason may name a person: it is stored only in the request and only its SHA-256 and length reach the audit trail.
 */
public final class RequestCreditTransfer {

    private final TransactionRunner transactionRunner;
    private final StudentDirectory students;
    private final StudentSiblings siblings;
    private final CreditTransferRepository transfers;
    private final TransferPlanner planner;
    private final CreditTransferViews views;
    private final AuditLogWriter auditLogWriter;
    private final Clock clock;

    public RequestCreditTransfer(TransactionRunner transactionRunner, StudentDirectory students, StudentSiblings siblings,
            CreditTransferRepository transfers, CreditApplicationRepository sources, PaymentAllocationRepository allocations,
            PayableCharges charges, AuditLogWriter auditLogWriter, Clock clock) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.students = Objects.requireNonNull(students, "students");
        this.siblings = Objects.requireNonNull(siblings, "siblings");
        this.transfers = Objects.requireNonNull(transfers, "transfers");
        this.planner = new TransferPlanner(sources, allocations, charges);
        this.views = new CreditTransferViews(students, charges, transfers);
        this.auditLogWriter = Objects.requireNonNull(auditLogWriter, "auditLogWriter");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Requests the transfer.
     *
     * @param amount a decimal string in HNL with at most two decimals, greater than zero
     * @param reason why, from 20 to 500 characters
     * @throws com.confia.payments.domain.IdempotencyKeyRequiredException when the key is missing
     * @throws com.confia.payments.domain.InvalidPaymentsValueException when the amount, the reason or the key is out of its bounds
     * @throws IdempotencyPayloadMismatchException when the key was used for another request
     * @throws ResourceNotFoundException when a student is not in the institution of the actor
     * @throws NotASiblingException when the students are the same or share no guardian with a current link
     * @throws com.confia.payments.domain.TransferExceedsAvailableException when the credit of the source or the debt of the sibling
     *         is less than the amount
     */
    public CreditTransferView request(AuthenticatedActor actor, String requestId, String idempotencyKey, UUID fromStudentId,
            UUID toStudentId, String amount, String reason) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(fromStudentId, "fromStudentId");
        Objects.requireNonNull(toStudentId, "toStudentId");
        UUID auditRequestId = PaymentRequests.requestId(Objects.requireNonNull(requestId, "requestId"));
        String key = PaymentRequests.key(idempotencyKey);
        Money money = PaymentAmounts.parse(amount);
        TransferReason because = TransferReason.of(reason);
        String hash = PaymentRequests.hash("credit-transfer-request", actor.accountId(), fromStudentId, toStudentId,
                money.toPlainString(), because.text());
        InstitutionId institution = new InstitutionId(actor.institutionId());
        try {
            return attempt(actor, auditRequestId, institution, key, fromStudentId, toStudentId, money, because, hash);
        } catch (RequestKeyTakenException lostTheRace) {
            // Another request committed the same key first: the second pass finds it by key and answers a replay, or refuses it as
            // another request. A second loss is the same answer, never an internal error.
            try {
                return attempt(actor, auditRequestId, institution, key, fromStudentId, toStudentId, money, because, hash);
            } catch (RequestKeyTakenException again) {
                throw new IdempotencyPayloadMismatchException();
            }
        }
    }

    private CreditTransferView attempt(AuthenticatedActor actor, UUID auditRequestId, InstitutionId institution, String key,
            UUID fromStudentId, UUID toStudentId, Money money, TransferReason because, String hash) {
        return transactionRunner.execute(actor.securityContext(auditRequestId.toString()), () -> {
            Optional<CreditTransferRequest> replay = transfers.findRequestByKey(institution, key);
            if (replay.isPresent()) {
                return answerReplay(institution, replay.get(), hash);
            }
            students.find(institution, fromStudentId).orElseThrow(ResourceNotFoundException::new);
            students.find(institution, toStudentId).orElseThrow(ResourceNotFoundException::new);
            Instant now = clock.instant();
            CreditTransferRequest request = CreditTransferRequest.open(UUID.randomUUID(), fromStudentId, toStudentId, money,
                    because, actor.accountId(), now, key, hash);
            if (!siblings.areSiblings(institution, fromStudentId, toStudentId)) {
                throw new NotASiblingException();
            }
            // A picture of this moment, to refuse at once what could not be approved; the approval plans it again under the locks.
            planner.plan(institution, fromStudentId, toStudentId, money);
            transfers.insertRequest(institution, request);
            auditLogWriter.append(PaymentsAudit.creditTransferRequested(actor, auditRequestId, request));
            return views.of(institution, request, null, now);
        });
    }

    private CreditTransferView answerReplay(InstitutionId institution, CreditTransferRequest existing, String hash) {
        if (!existing.answers(hash)) {
            throw new IdempotencyPayloadMismatchException();
        }
        CreditTransferDecision decision = transfers.findDecision(institution, existing.id()).orElse(null);
        return views.of(institution, existing, decision, clock.instant());
    }
}
