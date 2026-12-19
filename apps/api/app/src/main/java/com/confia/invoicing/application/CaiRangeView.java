package com.confia.invoicing.application;

import com.confia.invoicing.domain.AlertThresholds;
import com.confia.invoicing.domain.CaiRange;
import com.confia.invoicing.domain.Consumption;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * A CAI range as the web layer may see it, as of a day: the status is the displayed one (an overdue pending or active
 * range reads {@code expired}), the enumerations are their lowercase texts, and the consumption is already computed. The
 * percentage is text with two decimals.
 */
public record CaiRangeView(UUID id, String cai, String documentType, String establishmentCode,
        String emissionPointCode, long rangeFrom, long rangeTo, long currentNumber, LocalDate authorizedOn,
        LocalDate issuanceDeadline, String status, UUID registeredBy, UUID activatedBy, Instant activatedAt,
        UUID suspendedBy, Instant suspendedAt, String suspensionReason, long version, Instant createdAt,
        Instant updatedAt, ConsumptionView consumption) {

    /** What the range has used and how urgent that is. */
    public record ConsumptionView(long total, long consumed, long remaining, String percentConsumed,
            long daysRemaining, String consumptionLevel, String deadlineLevel, String alertLevel) {
    }

    static CaiRangeView of(CaiRange range, LocalDate today, AlertThresholds thresholds) {
        Consumption consumption = range.consumption(today, thresholds);
        return new CaiRangeView(range.id(), range.cai(), range.documentType().code(), range.establishmentCode(),
                range.emissionPointCode(), range.rangeFrom(), range.rangeTo(), range.currentNumber(),
                range.authorizedOn(), range.issuanceDeadline(), range.displayStatus(today).code(),
                range.registeredBy(), range.activatedBy(), range.activatedAt(), range.suspendedBy(),
                range.suspendedAt(), range.suspensionReason(), range.version(), range.createdAt(), range.updatedAt(),
                new ConsumptionView(consumption.total(), consumption.consumed(), consumption.remaining(),
                        consumption.percentConsumed().toPlainString(), consumption.daysRemaining(),
                        consumption.consumptionLevel().code(), consumption.deadlineLevel().code(),
                        consumption.alertLevel().code()));
    }
}
