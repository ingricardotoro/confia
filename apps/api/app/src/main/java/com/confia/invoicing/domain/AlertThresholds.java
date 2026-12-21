package com.confia.invoicing.domain;

/**
 * The thresholds that turn the consumption of a range and the days it has left into an {@link AlertLevel}.
 *
 * <p>The values of {@link #provisional()} are the ones that docs/04-cumplimiento-fiscal-sar.md, section 5, SUGGESTS
 * (70, 85 and 95 percent consumed; 60, 30 and 15 days left): PENDING VALIDATION WITH THE ACCOUNTANT (risk R02). That
 * document also says they are configurable per institution and never a constant of the program, so the aggregate does not
 * know them: the caller passes a set, and {@code provisional()} is the one place that names these figures until an
 * institution can configure its own (a later cut).
 *
 * @param informativePercent percent consumed from which the level is informative
 * @param warningPercent percent consumed from which the level is a warning
 * @param criticalPercent percent consumed from which the level is critical
 * @param informativeDays days left, at most, for the informative level
 * @param warningDays days left, at most, for the warning level
 * @param criticalDays days left, at most, for the critical level
 */
public record AlertThresholds(int informativePercent, int warningPercent, int criticalPercent, int informativeDays,
        int warningDays, int criticalDays) {

    public AlertThresholds {
        if (informativePercent < 1 || informativePercent >= warningPercent || warningPercent >= criticalPercent
                || criticalPercent > 100) {
            throw new IllegalArgumentException("the percentages must rise strictly within 1 to 100");
        }
        if (criticalDays < 0 || criticalDays >= warningDays || warningDays >= informativeDays) {
            throw new IllegalArgumentException("the days must fall strictly down to zero or more");
        }
    }

    /** PENDING VALIDATION WITH THE ACCOUNTANT: the thresholds suggested by docs/04, section 5. */
    public static AlertThresholds provisional() {
        return new AlertThresholds(70, 85, 95, 60, 30, 15);
    }
}
