package com.confia.invoicing.application;

import com.confia.invoicing.domain.RangeContinuity;
import java.time.LocalDate;
import java.util.UUID;

/**
 * The continuity of one CAI range as the web layer reads it: the figures of {@link RangeContinuity} with the type and the status as
 * their lowercase codes, so the {@code web} layer never touches the domain. Nothing here computes a figure.
 */
public record RangeContinuityView(UUID id, String cai, String documentType, String establishmentCode, String emissionPointCode,
        long rangeFrom, long rangeTo, long currentNumber, LocalDate authorizedOn, LocalDate issuanceDeadline, String status,
        long authorizedNumbers, long issued, long inForce, long voided, long justifiedVoided, long voidedWithoutDecision,
        long missingNumbers, long unjustifiedGaps, long documentsBeyondCounter, boolean hasIntegrityDefect, long unusedNumbers,
        long availableNumbers) {

    public static RangeContinuityView of(RangeContinuity c) {
        return new RangeContinuityView(c.rangeId(), c.cai(), c.documentType().code(), c.establishmentCode(), c.emissionPointCode(),
                c.rangeFrom(), c.rangeTo(), c.currentNumber(), c.authorizedOn(), c.issuanceDeadline(), c.status().code(),
                c.authorizedNumbers(), c.issued(), c.inForce(), c.voided(), c.justifiedVoided(), c.voidedWithoutDecision(),
                c.missingNumbers(), c.unjustifiedGaps(), c.documentsBeyondCounter(), c.hasIntegrityDefect(), c.unusedNumbers(),
                c.availableNumbers());
    }
}
