package com.confia.payments.application;

import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import com.confia.payments.domain.CreditRefundPlan;
import com.confia.payments.domain.CreditSource;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Reads the credit of the student that nothing reserves and asks the domain for the plan that reserves an amount
 * (docs/cortes/payments-credit-refund.md). The request and the approval use this one reading, so what a request checked is what an
 * approval would do at that moment. It runs inside the transaction of the caller; the approval locks the sub-account of the student
 * first and reads under that lock, the request reads without it. It does no arithmetic: sums and order are those of the domain.
 */
final class RefundPlanner {

    private final CreditApplicationRepository sources;

    RefundPlanner(CreditApplicationRepository sources) {
        this.sources = Objects.requireNonNull(sources, "sources");
    }

    /**
     * @throws com.confia.payments.domain.RefundExceedsAvailableException when the credit of the student that nothing reserves is
     *         less than the amount
     */
    CreditRefundPlan plan(InstitutionId institution, UUID studentId, Money amount) {
        List<CreditSource> credit = sources.creditSources(institution, studentId).stream()
                .filter(source -> source.amount().currency() == amount.currency()).toList();
        return CreditRefundPlan.of(amount, credit);
    }
}
