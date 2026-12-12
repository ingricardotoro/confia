package com.confia.payments.application;

import com.confia.charges.application.api.PayableCharges;
import com.confia.kernel.InstitutionId;
import com.confia.payments.application.CreditViews.CreditApplicationView;
import com.confia.payments.domain.CreditApplication;
import com.confia.payments.domain.ResourceNotFoundException;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.TransactionRunner;
import com.confia.students.application.directory.StudentDirectory;
import java.util.Objects;
import java.util.UUID;

/**
 * The history of the applications of the credit balance of a student, paginated in the server (docs/cortes/payments-credit-apply.md):
 * each one with who applied it, when and the allocations it created. Reads only, in a read-only transaction of the institution of the
 * actor: a student of another institution looks the same as one that does not exist.
 */
public final class ListCreditApplications {

    private final TransactionRunner transactionRunner;
    private final StudentDirectory students;
    private final CreditApplicationRepository applications;
    private final CreditViews views;

    public ListCreditApplications(TransactionRunner transactionRunner, StudentDirectory students,
            CreditApplicationRepository applications, PayableCharges charges) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.students = Objects.requireNonNull(students, "students");
        this.applications = Objects.requireNonNull(applications, "applications");
        this.views = new CreditViews(charges);
    }

    /**
     * One page of the applications of the student, sorted by a field of {@link CreditApplicationRepository#SORT_FIELDS} and always
     * ending on the identifier.
     *
     * @throws ResourceNotFoundException when the student is not in the institution of the actor
     */
    public Page<CreditApplicationView> list(AuthenticatedActor actor, String requestId, UUID studentId, PageRequest page) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(studentId, "studentId");
        Objects.requireNonNull(page, "page");
        InstitutionId institution = new InstitutionId(actor.institutionId());
        return transactionRunner.executeReadOnly(actor.securityContext(PaymentRequests.requestId(requestId).toString()),
                () -> {
                    students.find(institution, studentId).orElseThrow(ResourceNotFoundException::new);
                    Page<CreditApplication> found = applications.list(institution, studentId, page);
                    return new Page<>(views.applications(institution, found.items()), found.total(), found.page(),
                            found.size());
                });
    }
}
