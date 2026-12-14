package com.confia.payments.application;

import com.confia.charges.application.api.PayableCharges;
import com.confia.guardians.application.siblings.StudentSiblings;
import com.confia.kernel.CurrencyCode;
import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import com.confia.payments.domain.OpenCharge;
import com.confia.payments.domain.ResourceNotFoundException;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.TransactionRunner;
import com.confia.students.application.directory.StudentDirectory;
import com.confia.students.application.directory.StudentRef;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * The siblings of a student and what each one owes, per currency (docs/cortes/payments-credit-transfer.md): the students that share a
 * guardian with a current link, as {@code guardians} publishes them, with the sum of what is pending on their open charges. It is
 * what a screen shows to choose where the credit goes and how much fits there; the approval plans it again under the locks. Reads
 * only, in a read-only transaction of the institution of the actor: a student of another institution looks the same as one that does
 * not exist.
 */
public final class ViewCreditSiblings {

    private final TransactionRunner transactionRunner;
    private final StudentDirectory students;
    private final StudentSiblings siblings;
    private final PaymentAllocationRepository allocations;
    private final PayableCharges charges;

    /** What a sibling owes in one currency. */
    public record Debt(CurrencyCode currency, Money owed) {
    }

    /** A sibling with what it owes, only in the currencies where it owes something; the names are those of the registry. */
    public record SiblingView(UUID studentId, String studentCode, String firstName, String lastName, List<Debt> debts) {

        public SiblingView {
            debts = List.copyOf(debts);
        }

        /** The names of a minor never reach a log through this method. */
        @Override
        public String toString() {
            return "SiblingView[studentId=" + studentId + "]";
        }
    }

    public ViewCreditSiblings(TransactionRunner transactionRunner, StudentDirectory students, StudentSiblings siblings,
            PaymentAllocationRepository allocations, PayableCharges charges) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.students = Objects.requireNonNull(students, "students");
        this.siblings = Objects.requireNonNull(siblings, "siblings");
        this.allocations = Objects.requireNonNull(allocations, "allocations");
        this.charges = Objects.requireNonNull(charges, "charges");
    }

    /**
     * @throws ResourceNotFoundException when the student is not in the institution of the actor
     */
    public List<SiblingView> view(AuthenticatedActor actor, String requestId, UUID studentId) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(studentId, "studentId");
        InstitutionId institution = new InstitutionId(actor.institutionId());
        return transactionRunner.executeReadOnly(actor.securityContext(PaymentRequests.requestId(requestId).toString()),
                () -> {
                    students.find(institution, studentId).orElseThrow(ResourceNotFoundException::new);
                    Set<UUID> ids = siblings.siblingsOf(institution, studentId);
                    Map<UUID, StudentRef> refs = ids.isEmpty() ? Map.of() : students.findAll(institution, ids);
                    List<SiblingView> shown = new ArrayList<>();
                    for (StudentRef ref : refs.values()) {
                        shown.add(new SiblingView(ref.studentId(), ref.studentCode(), ref.firstName(), ref.lastName(),
                                debts(institution, ref.studentId())));
                    }
                    shown.sort(Comparator.comparing(SiblingView::studentCode).thenComparing(SiblingView::studentId));
                    return shown;
                });
    }

    private List<Debt> debts(InstitutionId institution, UUID siblingId) {
        List<Debt> debts = new ArrayList<>();
        for (CurrencyCode currency : CurrencyCode.values()) {
            Money owed = OpenCharge.pendingTotal(currency, OpenCharges.of(charges, allocations, institution, siblingId, currency));
            if (owed.isPositive()) {
                debts.add(new Debt(currency, owed));
            }
        }
        return debts;
    }
}
