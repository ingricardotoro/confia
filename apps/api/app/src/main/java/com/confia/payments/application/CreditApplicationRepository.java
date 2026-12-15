package com.confia.payments.application;

import com.confia.kernel.InstitutionId;
import com.confia.payments.domain.CreditApplication;
import com.confia.payments.domain.CreditSource;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Output port of the applications of the credit balance of a student (docs/cortes/payments-credit-apply.md). It inserts and reads:
 * nothing is updated or deleted, and the database refuses both to every role. The allocations an application creates are written
 * through {@link PaymentAllocationRepository}, between {@link #insert} and {@link #link}.
 */
public interface CreditApplicationRepository {

    /** The fields of the history a page can be sorted by. */
    Set<String> SORT_FIELDS = Set.of("appliedAt", "amount");

    /**
     * The confirmed payments of the student, in every currency, each with what its allocations already covered, what the refunds approved and not cancelled hold of it
     * (docs/cortes/payments-credit-refund.md) and the charges that
     * hold one of them. A declared, rejected or reversed payment is not a source. No order is promised: the plan orders them.
     */
    List<CreditSource> creditSources(InstitutionId institution, UUID studentId);

    /**
     * Writes the application itself, not its lines.
     *
     * @throws RequestKeyTakenException when another application committed the same key a moment ago
     */
    void insert(InstitutionId institution, CreditApplication application);

    /** Links an allocation, already written in this transaction, to the application that created it, at its place (from 1). */
    void link(InstitutionId institution, UUID applicationId, UUID allocationId, int position);

    Optional<CreditApplication> findByKey(InstitutionId institution, String requestKey);

    /** One page of the applications of the student with their lines, newest first unless the sort says otherwise. */
    Page<CreditApplication> list(InstitutionId institution, UUID studentId, PageRequest page);
}
