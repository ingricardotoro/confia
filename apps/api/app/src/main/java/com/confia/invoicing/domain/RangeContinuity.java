package com.confia.invoicing.domain;

import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * The continuity of the numbering of one CAI range (docs/cortes/invoicing-sequence-continuity.md; INV-26 and INV-28 of
 * docs/02-modelo-de-dominio.md; docs/04-cumplimiento-fiscal-sar.md, sections 4.4 and 11). Everything here is derived from the range and
 * from the counts of its documents; nothing is stored.
 *
 * <p>A number between the first number of the range and its counter was consumed. It is justified when a document carries it and, if
 * that document is voided, an approved decision backs the void. A consumed number without a document is a <em>missing</em> number,
 * and a voided document without an approved decision is a <em>voided without decision</em>; both are unjustified gaps. The database
 * refuses to create either (the insert trigger leaves no hole and a void needs its decision in the same transaction), so the report
 * proves it and shows the defect, never hides it, if the counter was moved by hand.
 *
 * <p>The numbers after the counter were never consumed. Of a suspended, expired or exhausted range they are <em>unused</em> (reported
 * apart, not gaps; PENDING VALIDATION WITH THE ACCOUNTANT, risk R02, whether the SAR wants them justified); of a pending or active
 * range they are still <em>available</em>.
 *
 * @param status the status the range SHOWS on the day: a pending or active range past its deadline shows expired
 */
public record RangeContinuity(UUID rangeId, String cai, FiscalDocumentType documentType, String establishmentCode,
        String emissionPointCode, long rangeFrom, long rangeTo, long currentNumber, LocalDate authorizedOn,
        LocalDate issuanceDeadline, CaiRangeStatus status, long issued, long inForce, long voided, long justifiedVoided,
        long missingNumbers, long documentsBeyondCounter) {

    public RangeContinuity {
        Objects.requireNonNull(rangeId, "rangeId");
        Objects.requireNonNull(documentType, "documentType");
        Objects.requireNonNull(status, "status");
    }

    /**
     * @param today the day of Honduras the report is read on
     * @throws IllegalArgumentException when more documents lie inside the counter than numbers the counter covers
     */
    public static RangeContinuity of(CaiRange range, LocalDate today, DocumentCounts counts) {
        Objects.requireNonNull(range, "range");
        Objects.requireNonNull(today, "today");
        Objects.requireNonNull(counts, "counts");
        long consumed = range.currentNumber() - range.rangeFrom() + 1;
        if (counts.insideCounter() > consumed) {
            throw new IllegalArgumentException("more documents than numbers consumed");
        }
        return new RangeContinuity(range.id(), range.cai(), range.documentType(), range.establishmentCode(),
                range.emissionPointCode(), range.rangeFrom(), range.rangeTo(), range.currentNumber(), range.authorizedOn(),
                range.issuanceDeadline(), range.displayStatus(today), counts.issued(), counts.inForce(), counts.voided(),
                counts.justifiedVoided(), consumed - counts.insideCounter(), counts.issued() - counts.insideCounter());
    }

    /** How many numbers the SAR authorized in this range. */
    public long authorizedNumbers() {
        return rangeTo - rangeFrom + 1;
    }

    /** The voided documents that no approved decision backs. */
    public long voidedWithoutDecision() {
        return voided - justifiedVoided;
    }

    /** The consumed numbers that no document justifies: the missing ones and the voided without an approved decision. */
    public long unjustifiedGaps() {
        return missingNumbers + voidedWithoutDecision();
    }

    /** True when the numbering of the range has a defect the database should have refused: a gap, or a document past the counter. */
    public boolean hasIntegrityDefect() {
        return unjustifiedGaps() > 0 || documentsBeyondCounter > 0;
    }

    /** The numbers after the counter of a range that will not issue them any more; they are not gaps. */
    public long unusedNumbers() {
        return switch (status) {
            case SUSPENDED, EXPIRED, EXHAUSTED -> rangeTo - currentNumber;
            case PENDING, ACTIVE -> 0;
        };
    }

    /** The numbers after the counter of a range that may still issue them. */
    public long availableNumbers() {
        return switch (status) {
            case PENDING, ACTIVE -> rangeTo - currentNumber;
            case SUSPENDED, EXPIRED, EXHAUSTED -> 0;
        };
    }
}
