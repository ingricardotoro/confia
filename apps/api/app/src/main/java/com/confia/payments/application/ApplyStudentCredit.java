package com.confia.payments.application;

import com.confia.charges.application.api.PayableCharges;
import com.confia.kernel.CurrencyCode;
import com.confia.kernel.InstitutionId;
import com.confia.kernel.UnsupportedCurrencyException;
import com.confia.ledger.application.api.LedgerPostingApi;
import com.confia.payments.application.CreditViews.CreditApplicationView;
import com.confia.payments.domain.CreditApplication;
import com.confia.payments.domain.CreditApplicationPlan;
import com.confia.payments.domain.InvalidPaymentsValueException;
import com.confia.payments.domain.PaymentAllocation;
import com.confia.payments.domain.ResourceNotFoundException;
import com.confia.shared.audit.AuditLogWriter;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.IdempotencyPayloadMismatchException;
import com.confia.shared.security.TransactionRunner;
import com.confia.students.application.directory.StudentDirectory;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * A person applies the credit balance of a student, in one currency, to the open charges of the same student (docs/cortes/payments-
 * credit-apply.md): the credit is what the confirmed payments of the student left after their allocations, the charges are served in
 * the order of a registration, and what does not fit stays as credit. It writes NOTHING in the ledger, because the credit is already
 * the negative balance of the student receivable; it writes the allocations (the same insert-only rows a registration writes), the
 * record of the application that names them, and the audit entry, all in ONE database transaction opened by the transactional
 * component.
 *
 * <p>The sub-account of the student in the ledger is locked FIRST ({@code SELECT ... FOR UPDATE}, ADR-0010) and payments and charges
 * are read under that lock, so two applications, or an application and a registration, a void or a reversal of the same student take
 * turns and the second one sees what the first did. The {@code Idempotency-Key} is stored permanently on the application with the
 * hash of what it asked, which includes the actor.
 */
public final class ApplyStudentCredit {

    private final TransactionRunner transactionRunner;
    private final StudentDirectory students;
    private final CreditApplicationRepository applications;
    private final PaymentAllocationRepository allocations;
    private final LedgerPostingApi ledger;
    private final CreditPlanner planner;
    private final CreditViews views;
    private final AuditLogWriter auditLogWriter;
    private final Clock clock;

    public ApplyStudentCredit(TransactionRunner transactionRunner, StudentDirectory students,
            CreditApplicationRepository applications, PaymentAllocationRepository allocations, PayableCharges charges,
            LedgerPostingApi ledger, AuditLogWriter auditLogWriter, Clock clock) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.students = Objects.requireNonNull(students, "students");
        this.applications = Objects.requireNonNull(applications, "applications");
        this.allocations = Objects.requireNonNull(allocations, "allocations");
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.planner = new CreditPlanner(applications, allocations, charges);
        this.views = new CreditViews(charges);
        this.auditLogWriter = Objects.requireNonNull(auditLogWriter, "auditLogWriter");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Applies the credit.
     *
     * @param currency the ISO code of the currency whose credit is applied; each request applies one currency
     * @throws com.confia.payments.domain.IdempotencyKeyRequiredException when the key is missing
     * @throws InvalidPaymentsValueException when the key or the currency is out of its bounds
     * @throws IdempotencyPayloadMismatchException when the key was used for another request
     * @throws ResourceNotFoundException when the student is not in the institution of the actor
     * @throws com.confia.payments.domain.NothingToApplyException when there is no credit or no open charge to receive it
     */
    public CreditApplicationView apply(AuthenticatedActor actor, String requestId, String idempotencyKey, UUID studentId,
            String currency) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(studentId, "studentId");
        UUID auditRequestId = PaymentRequests.requestId(Objects.requireNonNull(requestId, "requestId"));
        String key = PaymentRequests.key(idempotencyKey);
        CurrencyCode code = currency(currency);
        String hash = PaymentRequests.hash("credit-apply", actor.accountId(), studentId, code.name());
        InstitutionId institution = new InstitutionId(actor.institutionId());
        try {
            return attempt(actor, auditRequestId, institution, key, studentId, code, hash);
        } catch (RequestKeyTakenException lostTheRace) {
            // Another request committed the same key first: the second pass finds it by key and answers a replay, or refuses it as
            // another request. A second loss is the same answer, never an internal error.
            try {
                return attempt(actor, auditRequestId, institution, key, studentId, code, hash);
            } catch (RequestKeyTakenException again) {
                throw new IdempotencyPayloadMismatchException();
            }
        }
    }

    private static CurrencyCode currency(String currency) {
        try {
            return CurrencyCode.fromIsoCode(Objects.requireNonNull(currency, "currency"));
        } catch (UnsupportedCurrencyException e) {
            throw new InvalidPaymentsValueException();
        }
    }

    private CreditApplicationView attempt(AuthenticatedActor actor, UUID auditRequestId, InstitutionId institution, String key,
            UUID studentId, CurrencyCode currency, String hash) {
        return transactionRunner.execute(actor.securityContext(auditRequestId.toString()), () -> {
            Optional<CreditApplication> replay = applications.findByKey(institution, key);
            if (replay.isPresent()) {
                return answerReplay(institution, replay.get(), hash);
            }
            students.find(institution, studentId).orElseThrow(ResourceNotFoundException::new);
            // The lock comes first and everything is read under it: an application, a registration, a void or a reversal that
            // committed while this waited is seen now, and the key is looked up again for the same reason.
            ledger.lockStudentAccounts(PaymentPoster.ledgerActor(actor, auditRequestId),
                    List.of(new LedgerPostingApi.AccountKey(studentId, currency)));
            Optional<CreditApplication> underLock = applications.findByKey(institution, key);
            if (underLock.isPresent()) {
                return answerReplay(institution, underLock.get(), hash);
            }
            CreditApplicationPlan plan = planner.plan(institution, studentId, currency);
            CreditApplication application = CreditApplication.of(UUID.randomUUID(), studentId, plan, actor.accountId(),
                    clock.instant(), key, hash);
            applications.insert(institution, application);
            int position = 0;
            for (PaymentAllocation allocation : application.allocations()) {
                allocations.insert(institution, allocation);
                applications.link(institution, application.id(), allocation.id(), ++position);
            }
            auditLogWriter.append(PaymentsAudit.creditApplied(actor, auditRequestId, application));
            return views.application(institution, application);
        });
    }

    private CreditApplicationView answerReplay(InstitutionId institution, CreditApplication existing, String hash) {
        if (!existing.answers(hash)) {
            throw new IdempotencyPayloadMismatchException();
        }
        return views.application(institution, existing);
    }
}
