package com.confia.charges.domain;

import com.confia.kernel.Money;
import java.util.Objects;

/**
 * What has been paid on a charge, what has been adjusted in favor of the student and what is still outstanding, DERIVED every time
 * from the total of the charge, the sum of the allocations of the payments and the sum of the approved adjustments
 * (docs/cortes/payments-register.md, docs/cortes/charges-adjustments.md; rule 4 of CLAUDE.md): none is a stored field. A voided
 * charge owes nothing and has no payments or adjustments (a charge with either cannot be voided). The outstanding amount never goes
 * below zero, whatever the allocations say.
 */
public record ChargeBalance(Money paid, Money adjusted, Money outstanding) {

    public ChargeBalance {
        Objects.requireNonNull(paid, "paid");
        Objects.requireNonNull(adjusted, "adjusted");
        Objects.requireNonNull(outstanding, "outstanding");
    }

    /** The balance of a charge with no adjustments. */
    public static ChargeBalance of(Money total, Money allocated, boolean voided) {
        return of(total, allocated, Money.zero(total.currency()), voided);
    }

    /**
     * @param total the total of the charge
     * @param allocated the sum of the allocations of the payments to the charge, in the same currency
     * @param adjusted the sum of the approved adjustments of the charge, in the same currency
     * @param voided whether a void record exists for the charge
     */
    public static ChargeBalance of(Money total, Money allocated, Money adjusted, boolean voided) {
        Money none = Money.zero(total.currency());
        if (voided) {
            return new ChargeBalance(none, none, none);
        }
        Money remaining = total.subtract(allocated).subtract(adjusted);
        return new ChargeBalance(allocated, adjusted, remaining.isNegative() ? none : remaining);
    }
}
