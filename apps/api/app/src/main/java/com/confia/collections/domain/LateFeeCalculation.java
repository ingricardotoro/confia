package com.confia.collections.domain;

import com.confia.kernel.Money;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * The late fee of the overdue charges of a student under one rule (INV-49 to INV-54 of docs/02-modelo-de-dominio.md;
 * docs/cortes/collections-dunning-rules.md, S1 to S4). A pure calculation: it reads nothing, writes nothing and never looks at the
 * clock, so the same inputs always give the same answer.
 *
 * <p>Per overdue charge, and never over the total of the account (S1). The base is what is pending on the charge. The days late are
 * calendar days from the due date to the cutoff, both days of Honduras (S3). A charge is overdue when its due date is before the
 * cutoff, so a charge due on the cutoff day is not. The fee is zero while {@code daysLate <= graceDays}: the last day without a fee is
 * the due date plus the grace days and the fee starts the day after. From then on the fee is set once (S2): a fixed amount, or the
 * exact base times the percentage rounded once to cents, {@code HALF_UP} (S3, owner decision 2026-12-31); the cap holds it back. There is no
 * late fee over a late fee: the base is never a fee already charged, because this slice applies none (S2). A student that holds an
 * exempt scholarship pays none (S4). A charge in another currency than the rule's is not converted: it is shown as not applicable.
 */
public final class LateFeeCalculation {

    private LateFeeCalculation() {
    }

    /**
     * The late fee of one charge. The checks run in this order: not overdue, nothing pending, other currency, exempt, in grace, fee.
     *
     * @param heldExemptScholarshipIds the scholarships the student holds; only those the rule marks as exempt count
     * @param cutoff the day of Honduras the fee is computed for
     */
    public static LateFeeLine line(DunningRule rule, ChargeBalance charge, LocalDate cutoff,
            Set<UUID> heldExemptScholarshipIds) {
        Objects.requireNonNull(rule, "rule");
        Objects.requireNonNull(charge, "charge");
        Objects.requireNonNull(cutoff, "cutoff");
        Objects.requireNonNull(heldExemptScholarshipIds, "heldExemptScholarshipIds");
        Money base = charge.pending();
        long daysLate = Math.max(0, ChronoUnit.DAYS.between(charge.dueOn(), cutoff));
        LocalDate graceEndsOn = charge.dueOn().plusDays(rule.graceDays());
        Money none = Money.zero(rule.currency());
        if (!charge.dueOn().isBefore(cutoff)) {
            return without(charge, base, daysLate, graceEndsOn, LateFeeStatus.NOT_OVERDUE, none, List.of());
        }
        if (!base.isPositive()) {
            return without(charge, base, daysLate, graceEndsOn, LateFeeStatus.NO_BALANCE, none, List.of());
        }
        if (base.currency() != rule.currency()) {
            return without(charge, base, daysLate, graceEndsOn, LateFeeStatus.OTHER_CURRENCY, none, List.of());
        }
        List<UUID> exemptedBy = rule.exemptScholarshipIds().stream().filter(heldExemptScholarshipIds::contains).toList();
        if (!exemptedBy.isEmpty()) {
            return without(charge, base, daysLate, graceEndsOn, LateFeeStatus.EXEMPT, none, exemptedBy);
        }
        if (daysLate <= rule.graceDays()) {
            return without(charge, base, daysLate, graceEndsOn, LateFeeStatus.IN_GRACE, none, List.of());
        }
        // The exact share is rounded once to cents (owner decision 2026-12-31); the fixed fee and the cap are already whole cents.
        Money raw = rule.feeType() == LateFeeType.FIXED ? rule.fixedFee()
                : base.percentageToMinorUnit(rule.percentage(), RoundingMode.HALF_UP);
        boolean capApplied = raw.isGreaterThan(rule.cap());
        Money fee = capApplied ? rule.cap() : raw;
        return new LateFeeLine(charge.chargeId(), charge.conceptCode(), charge.dueOn(), base, daysLate, graceEndsOn,
                LateFeeStatus.FEE, raw, rule.cap(), capApplied, fee, List.of());
    }

    /**
     * The simulation for the charges of a student: a line for each charge that is overdue at the cutoff and has something pending,
     * oldest due date first (ties by charge), and the total of the fees. The other charges are not listed.
     */
    public static LateFeeSimulation simulate(DunningRule rule, LocalDate cutoff, List<ChargeBalance> charges,
            Set<UUID> heldExemptScholarshipIds) {
        Objects.requireNonNull(charges, "charges");
        List<LateFeeLine> lines = charges.stream()
                .sorted(Comparator.comparing(ChargeBalance::dueOn).thenComparing(charge -> charge.chargeId().toString()))
                .map(charge -> line(rule, charge, cutoff, heldExemptScholarshipIds))
                .filter(line -> line.status() != LateFeeStatus.NOT_OVERDUE && line.status() != LateFeeStatus.NO_BALANCE)
                .toList();
        Money total = Money.zero(rule.currency());
        for (LateFeeLine line : lines) {
            total = total.add(line.fee());
        }
        return new LateFeeSimulation(rule.currency(), cutoff, lines, total);
    }

    private static LateFeeLine without(ChargeBalance charge, Money base, long daysLate, LocalDate graceEndsOn,
            LateFeeStatus status, Money zero, List<UUID> exemptedBy) {
        return new LateFeeLine(charge.chargeId(), charge.conceptCode(), charge.dueOn(), base, daysLate, graceEndsOn, status,
                null, null, false, zero, exemptedBy);
    }
}
