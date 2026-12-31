package com.confia.collections.application;

import com.confia.collections.domain.DunningRule;
import com.confia.collections.domain.LateFeeLine;
import com.confia.collections.domain.LateFeeSimulation;
import com.confia.kernel.Money;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The simulation of the late fee of a student as the web layer may see it: the terms of the rule that were applied, one line per
 * overdue charge with every intermediate value, and the total. Nothing here was applied to the ledger. The amounts are exact; the web
 * layer rounds them for presentation, and the fee before the cap is already in cents (the web shows it with four decimals, the last two zero).
 */
public record LateFeeSimulationView(UUID studentId, UUID ruleId, String ruleStatus, LocalDate cutoff, String currency,
        int graceDays, String feeType, Money fixedFee, String percentage, Money cap, List<Line> lines, Money totalFee) {

    public LateFeeSimulationView {
        lines = List.copyOf(lines);
    }

    /** One overdue charge; {@code rawFee}, {@code cap} and {@code capApplied} only mean something when the status is {@code fee}. */
    public record Line(UUID chargeId, String conceptCode, LocalDate dueOn, Money base, long daysLate,
            LocalDate graceEndsOn, String status, Money rawFee, Money cap, boolean capApplied, Money fee,
            List<ExemptScholarship> exemptedBy) {

        public Line {
            exemptedBy = List.copyOf(exemptedBy);
        }
    }

    /** A scholarship that exempts the charge. */
    public record ExemptScholarship(UUID id, String code) {
    }

    static LateFeeSimulationView of(UUID studentId, DunningRule rule, LateFeeSimulation simulation,
            Map<UUID, String> heldCodes) {
        List<Line> lines = simulation.lines().stream().map(line -> lineOf(line, heldCodes)).toList();
        return new LateFeeSimulationView(studentId, rule.id(), rule.status().code(), simulation.cutoff(),
                simulation.currency().name(), rule.graceDays(), rule.feeType().code(), rule.fixedFee(),
                rule.percentage() == null ? null : rule.percentage().toPlainString(), rule.cap(), lines,
                simulation.totalFee());
    }

    private static Line lineOf(LateFeeLine line, Map<UUID, String> heldCodes) {
        return new Line(line.chargeId(), line.conceptCode(), line.dueOn(), line.base(), line.daysLate(), line.graceEndsOn(),
                line.status().code(), line.rawFee(), line.cap(), line.capApplied(), line.fee(),
                line.exemptedBy().stream().map(id -> new ExemptScholarship(id, heldCodes.get(id))).toList());
    }
}
