package com.confia.payments.domain;

import com.confia.kernel.Money;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * A charge of the student that is still active, as the allocation sees it: what it totals, what earlier payments already covered and
 * what approved adjustments in favor of the student took off it. What is outstanding is derived here every time and never stored (rule
 * 4 of CLAUDE.md). {@code conceptCode} only breaks a tie of due date and period, so a charge whose concept has no code sorts after the
 * others.
 */
public record OpenCharge(UUID chargeId, UUID paymentConceptId, String conceptCode, LocalDate periodStart, LocalDate dueOn,
        Money total, Money allocated, Money adjusted) {

    public OpenCharge {
        Objects.requireNonNull(chargeId, "chargeId");
        Objects.requireNonNull(periodStart, "periodStart");
        Objects.requireNonNull(dueOn, "dueOn");
        Objects.requireNonNull(total, "total");
        Objects.requireNonNull(allocated, "allocated");
        Objects.requireNonNull(adjusted, "adjusted");
    }

    /** A charge with no adjustments. */
    public OpenCharge(UUID chargeId, UUID paymentConceptId, String conceptCode, LocalDate periodStart, LocalDate dueOn,
            Money total, Money allocated) {
        this(chargeId, paymentConceptId, conceptCode, periodStart, dueOn, total, allocated, Money.zero(total.currency()));
    }

    /** The same charge after payments covered {@code amount} more of it. */
    public OpenCharge covering(Money amount) {
        return new OpenCharge(chargeId, paymentConceptId, conceptCode, periodStart, dueOn, total, allocated.add(amount), adjusted);
    }

    /** What is owed on all of these charges, in {@code currency}: the sum of what is pending on each. */
    public static Money pendingTotal(com.confia.kernel.CurrencyCode currency, List<OpenCharge> charges) {
        Money owed = Money.zero(currency);
        for (OpenCharge charge : charges) {
            owed = owed.add(charge.pending());
        }
        return owed;
    }

    /** What is still owed on the charge: its total minus what payments covered and adjustments took off, never below zero. */
    public Money pending() {
        Money pending = total.subtract(allocated).subtract(adjusted);
        return pending.isNegative() ? Money.zero(total.currency()) : pending;
    }
}
