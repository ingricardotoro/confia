package com.confia.payments.application;

import com.confia.guardians.application.siblings.StudentSiblings;
import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import com.confia.payments.application.CreditRefundRepository.RefundFile;
import com.confia.payments.domain.CreditRefundRequest;
import com.confia.payments.domain.InvalidPaymentsValueException;
import com.confia.payments.domain.NotAGuardianOfStudentException;
import com.confia.payments.domain.PaymentAmounts;
import com.confia.payments.domain.PaymentMethod;
import com.confia.payments.domain.RefundReason;
import com.confia.payments.domain.ResourceNotFoundException;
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
 * The request to refund part or all of the credit balance of a student to a guardian, in cash or by bank transfer
 * (docs/cortes/payments-credit-refund.md): the student, the guardian, the method, an amount and a reason, which another person
 * approves before anything is reserved, and which a cashier or whoever makes the transfer delivers after that. The request writes
 * NOTHING in the ledger, the payments or the cash: it is a record, with the request key and the audit entry, all in ONE database
 * transaction opened by the transactional component. The student must exist in the institution, the guardian must have a current
 * link with the student (the lookup {@code guardians} publishes), and the amount must fit the credit that nothing reserves; the
 * approval checks it all again under the lock.
 *
 * <p>The {@code Idempotency-Key} is stored permanently on the request with the hash of what it asked, which includes the actor. The
 * reason may name a person: it is stored only in the request and only its SHA-256 and length reach the audit trail.
 */
public final class RequestCreditRefund {

    private final TransactionRunner transactionRunner;
    private final StudentDirectory students;
    private final StudentSiblings guardianLinks;
    private final CreditRefundRepository refunds;
    private final RefundPlanner planner;
    private final CreditRefundViews views;
    private final AuditLogWriter auditLogWriter;
    private final Clock clock;

    public RequestCreditRefund(TransactionRunner transactionRunner, StudentDirectory students, StudentSiblings guardianLinks,
            CreditRefundRepository refunds, CreditApplicationRepository sources, AuditLogWriter auditLogWriter, Clock clock) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.students = Objects.requireNonNull(students, "students");
        this.guardianLinks = Objects.requireNonNull(guardianLinks, "guardianLinks");
        this.refunds = Objects.requireNonNull(refunds, "refunds");
        this.planner = new RefundPlanner(sources);
        this.views = new CreditRefundViews(students, refunds);
        this.auditLogWriter = Objects.requireNonNull(auditLogWriter, "auditLogWriter");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Requests the refund.
     *
     * @param method {@code CASH} or {@code BANK_TRANSFER}
     * @param amount a decimal string in HNL with at most two decimals, greater than zero
     * @param reason why, from 20 to 500 characters
     * @throws com.confia.payments.domain.IdempotencyKeyRequiredException when the key is missing
     * @throws InvalidPaymentsValueException when the method, the amount, the reason or the key is out of its bounds
     * @throws IdempotencyPayloadMismatchException when the key was used for another request
     * @throws ResourceNotFoundException when the student is not in the institution of the actor
     * @throws NotAGuardianOfStudentException when the guardian has no current link with the student
     * @throws com.confia.payments.domain.RefundExceedsAvailableException when the credit that nothing reserves is less than the
     *         amount
     */
    public CreditRefundView request(AuthenticatedActor actor, String requestId, String idempotencyKey, UUID studentId,
            UUID guardianId, String method, String amount, String reason) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(studentId, "studentId");
        Objects.requireNonNull(guardianId, "guardianId");
        UUID auditRequestId = PaymentRequests.requestId(Objects.requireNonNull(requestId, "requestId"));
        String key = PaymentRequests.key(idempotencyKey);
        PaymentMethod how = PaymentMethod.registrableOfName(method).orElseThrow(InvalidPaymentsValueException::new);
        Money money = PaymentAmounts.parse(amount);
        RefundReason because = RefundReason.of(reason);
        String hash = PaymentRequests.hash("credit-refund-request", actor.accountId(), studentId, guardianId, how.name(),
                money.toPlainString(), because.text());
        InstitutionId institution = new InstitutionId(actor.institutionId());
        try {
            return attempt(actor, auditRequestId, institution, key, studentId, guardianId, how, money, because, hash);
        } catch (RequestKeyTakenException lostTheRace) {
            // Another request committed the same key first: the second pass finds it by key and answers a replay, or refuses it as
            // another request. A second loss is the same answer, never an internal error.
            try {
                return attempt(actor, auditRequestId, institution, key, studentId, guardianId, how, money, because, hash);
            } catch (RequestKeyTakenException again) {
                throw new IdempotencyPayloadMismatchException();
            }
        }
    }

    private CreditRefundView attempt(AuthenticatedActor actor, UUID auditRequestId, InstitutionId institution, String key,
            UUID studentId, UUID guardianId, PaymentMethod method, Money money, RefundReason because, String hash) {
        return transactionRunner.execute(actor.securityContext(auditRequestId.toString()), () -> {
            Optional<CreditRefundRequest> replay = refunds.findRequestByKey(institution, key);
            if (replay.isPresent()) {
                return answerReplay(institution, replay.get(), hash);
            }
            students.find(institution, studentId).orElseThrow(ResourceNotFoundException::new);
            Instant now = clock.instant();
            CreditRefundRequest request = CreditRefundRequest.open(UUID.randomUUID(), studentId, guardianId, method, money,
                    because, actor.accountId(), now, key, hash);
            if (!guardianLinks.hasCurrentLink(institution, guardianId, studentId)) {
                throw new NotAGuardianOfStudentException();
            }
            // A picture of this moment, to refuse at once what could not be approved; the approval plans it again under the lock.
            planner.plan(institution, studentId, money);
            refunds.insertRequest(institution, request);
            auditLogWriter.append(PaymentsAudit.creditRefundRequested(actor, auditRequestId, request));
            return views.of(institution, new RefundFile(request, null, null, null), now);
        });
    }

    private CreditRefundView answerReplay(InstitutionId institution, CreditRefundRequest existing, String hash) {
        if (!existing.answers(hash)) {
            throw new IdempotencyPayloadMismatchException();
        }
        return views.of(institution, refunds.find(institution, existing.id()).orElseThrow(ResourceNotFoundException::new),
                clock.instant());
    }
}
