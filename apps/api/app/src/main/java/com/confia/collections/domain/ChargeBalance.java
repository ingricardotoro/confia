package com.confia.collections.domain;

import com.confia.kernel.Money;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * What a charge of a student stands at, as the late fee reads it: its total, what payments that were not reversed covered, and what
 * approved adjustments in favor of the student took off. What is pending is derived here every time and never stored (rule 4 of
 * CLAUDE.md): total minus both, never below zero. The three amounts are in the currency of the charge.
 */
public record ChargeBalance(UUID chargeId, String conceptCode, LocalDate dueOn, Money total, Money paid, Money adjusted) {

    public ChargeBalance {
        Objects.requireNonNull(chargeId, "chargeId");
        Objects.requireNonNull(dueOn, "dueOn");
        Objects.requireNonNull(total, "total");
        Objects.requireNonNull(paid, "paid");
        Objects.requireNonNull(adjusted, "adjusted");
        if (paid.currency() != total.currency() || adjusted.currency() != total.currency()) {
            throw new IllegalArgumentException("the amounts of a charge are in one currency");
        }
    }

    /** What is still owed on the charge: total minus paid minus adjusted, never below zero. */
    public Money pending() {
        Money pending = total.subtract(paid).subtract(adjusted);
        return pending.isNegative() ? Money.zero(total.currency()) : pending;
    }
}
