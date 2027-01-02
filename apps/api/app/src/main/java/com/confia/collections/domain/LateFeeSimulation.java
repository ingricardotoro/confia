package com.confia.collections.domain;

import com.confia.kernel.CurrencyCode;
import com.confia.kernel.Money;
import java.time.LocalDate;
import java.util.List;

/**
 * The result of applying a rule to the overdue charges of a student at a cutoff date: one line per overdue charge with a balance and
 * the total of the fees, in the currency of the rule. Nothing here is applied to the ledger.
 *
 * @param totalFee the sum of the fees of the lines that carry one; each line is already in cents, so the sum is exact
 */
public record LateFeeSimulation(CurrencyCode currency, LocalDate cutoff, List<LateFeeLine> lines, Money totalFee) {

    public LateFeeSimulation {
        lines = List.copyOf(lines);
    }
}
