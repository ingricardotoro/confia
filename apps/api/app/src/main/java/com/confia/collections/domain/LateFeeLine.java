package com.confia.collections.domain;

import com.confia.kernel.Money;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * The late fee of one overdue charge with every intermediate value, so a person can follow the calculation line by line: the base
 * (what is pending), the days late, the day the grace ends, the exact fee before the cap (four decimals), whether the cap held it
 * back, and the fee rounded once to cents. {@code rawFee}, {@code cap} and {@code capApplied} only mean something for {@link
 * LateFeeStatus#FEE}; {@code fee} is zero for every other status and is in the currency of the rule.
 *
 * @param base what is pending on the charge, in the currency of the charge
 * @param daysLate calendar days from the due date to the cutoff, 0 when not overdue
 * @param graceEndsOn the last day without a fee: the due date plus the grace days; the fee starts the day after
 * @param rawFee the fee at four decimals before the cap, {@code null} unless a fee applies
 * @param cap the cap of the rule, {@code null} unless a fee applies
 * @param exemptedBy the scholarships of the student that exempt it, only for {@link LateFeeStatus#EXEMPT}
 */
public record LateFeeLine(UUID chargeId, String conceptCode, LocalDate dueOn, Money base, long daysLate,
        LocalDate graceEndsOn, LateFeeStatus status, Money rawFee, Money cap, boolean capApplied, Money fee,
        List<UUID> exemptedBy) {

    public LateFeeLine {
        exemptedBy = List.copyOf(exemptedBy);
    }
}
