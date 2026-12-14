package com.confia.payments.application;

import com.confia.charges.application.api.PayableCharges;
import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import com.confia.payments.domain.CreditSource;
import com.confia.payments.domain.CreditTransferPlan;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Reads the credit of the source student and the open charges of the sibling and asks the domain for the plan that covers an amount
 * (docs/cortes/payments-credit-transfer.md). The request and the approval use this one reading, so what a request checked is what an
 * approval would do at that moment. It runs inside the transaction of the caller; the approval locks the sub-accounts of both students
 * first and reads under those locks, the request reads without them. It does no arithmetic: sums and order are those of the domain.
 */
final class TransferPlanner {

    private final CreditApplicationRepository sources;
    private final PaymentAllocationRepository allocations;
    private final PayableCharges charges;

    TransferPlanner(CreditApplicationRepository sources, PaymentAllocationRepository allocations, PayableCharges charges) {
        this.sources = Objects.requireNonNull(sources, "sources");
        this.allocations = Objects.requireNonNull(allocations, "allocations");
        this.charges = Objects.requireNonNull(charges, "charges");
    }

    /**
     * @throws com.confia.payments.domain.TransferExceedsAvailableException when the credit of the source or the debt of the sibling
     *         is less than the amount
     */
    CreditTransferPlan plan(InstitutionId institution, UUID fromStudentId, UUID toStudentId, Money amount) {
        List<CreditSource> credit = sources.creditSources(institution, fromStudentId).stream()
                .filter(source -> source.amount().currency() == amount.currency()).toList();
        return CreditTransferPlan.of(amount, credit,
                OpenCharges.of(charges, allocations, institution, toStudentId, amount.currency()));
    }
}
