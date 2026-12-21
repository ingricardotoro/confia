package com.confia.invoicing.domain;

import java.math.BigDecimal;

/**
 * What a range has used and what it has left, as of a day. A count is a count, not money.
 *
 * @param total the numbers the SAR authorized, {@code rangeTo - rangeFrom + 1}
 * @param consumed the numbers already assigned, {@code currentNumber - rangeFrom + 1}
 * @param remaining {@code total - consumed}
 * @param percentConsumed {@code consumed / total} in percent, rounded {@code HALF_UP} to two decimals for display; the
 *     levels never read it, they compare the exact counts
 * @param daysRemaining days from today to the deadline, zero on the deadline day and never negative
 * @param consumptionLevel the level by the numbers used
 * @param deadlineLevel the level by the days left
 * @param alertLevel the higher of the two
 */
public record Consumption(long total, long consumed, long remaining, BigDecimal percentConsumed, long daysRemaining,
        AlertLevel consumptionLevel, AlertLevel deadlineLevel, AlertLevel alertLevel) {
}
