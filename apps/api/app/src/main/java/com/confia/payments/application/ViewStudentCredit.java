package com.confia.payments.application;

import com.confia.charges.application.api.PayableCharges;
import com.confia.kernel.InstitutionId;
import com.confia.payments.application.CreditViews.CurrencyCredit;
import com.confia.payments.application.CreditViews.StudentCredit;
import com.confia.payments.domain.ResourceNotFoundException;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.TransactionRunner;
import com.confia.students.application.directory.StudentDirectory;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * The credit balance of a student that can be applied (docs/cortes/payments-credit-apply.md): per currency, the sum of what the
 * confirmed payments of the student have left after their allocations, how much of it the open charges can receive now and which
 * payment would pay which charge. Reads only, in a read-only transaction of the institution of the actor: a student of another
 * institution looks the same as one that does not exist. The preview is a picture of one moment; the application computes the plan
 * again under the lock.
 */
public final class ViewStudentCredit {

    private final TransactionRunner transactionRunner;
    private final StudentDirectory students;
    private final CreditPlanner planner;
    private final CreditViews views;

    public ViewStudentCredit(TransactionRunner transactionRunner, StudentDirectory students,
            CreditApplicationRepository applications, PaymentAllocationRepository allocations, PayableCharges charges) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.students = Objects.requireNonNull(students, "students");
        this.planner = new CreditPlanner(applications, allocations, charges);
        this.views = new CreditViews(charges);
    }

    /**
     * @throws ResourceNotFoundException when the student is not in the institution of the actor
     */
    public StudentCredit view(AuthenticatedActor actor, String requestId, UUID studentId) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(studentId, "studentId");
        InstitutionId institution = new InstitutionId(actor.institutionId());
        return transactionRunner.executeReadOnly(actor.securityContext(PaymentRequests.requestId(requestId).toString()),
                () -> {
                    students.find(institution, studentId).orElseThrow(ResourceNotFoundException::new);
                    List<CurrencyCredit> credits = planner.plans(institution, studentId).stream()
                            .map(plan -> views.currency(institution, plan)).toList();
                    return new StudentCredit(studentId, credits);
                });
    }
}
