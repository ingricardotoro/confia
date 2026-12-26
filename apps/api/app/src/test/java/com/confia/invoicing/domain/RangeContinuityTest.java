package com.confia.invoicing.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * What the continuity report derives for one CAI range from its counter and from the counts of its documents
 * (docs/cortes/invoicing-sequence-continuity.md; INV-26 and INV-28). Every fiscal rule is PROVISIONAL (risk R02).
 */
class RangeContinuityTest {

    private static final Instant T0 = Instant.parse("2026-12-01T15:00:00Z");
    private static final LocalDate AUTHORIZED = LocalDate.of(2026, 1, 1);
    private static final LocalDate DEADLINE = LocalDate.of(2027, 6, 30);
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 25);
    private static final UUID PERSON = UUID.fromString("00000000-0000-0000-0000-0000000000a1");

    /** A range of 1..100 with this status and counter. */
    private static CaiRange range(CaiRangeStatus status, long current) {
        return range(status, 1, 100, current, DEADLINE);
    }

    private static CaiRange range(CaiRangeStatus status, long from, long to, long current, LocalDate deadline) {
        boolean suspended = status == CaiRangeStatus.SUSPENDED;
        boolean activated = status != CaiRangeStatus.PENDING;
        return CaiRange.rehydrate(UUID.randomUUID(), "ABC-123", FiscalDocumentType.INVOICE, "001", "002", from, to, current,
                AUTHORIZED, deadline, status, PERSON, activated ? UUID.randomUUID() : null, activated ? T0 : null,
                suspended ? PERSON : null, suspended ? T0 : null, suspended ? "motivo de prueba" : null, 1, T0, T0);
    }

    private static DocumentCounts counts(long issued, long inForce, long voided, long justified, long inside) {
        return new DocumentCounts(issued, inForce, voided, justified, inside);
    }

    @Test
    void aRangeWhoseEveryNumberUpToTheCounterHasADocumentHasNoUnjustifiedGap() {
        RangeContinuity continuity = RangeContinuity.of(range(CaiRangeStatus.ACTIVE, 10), TODAY, counts(10, 10, 0, 0, 10));

        assertThat(continuity.missingNumbers()).isZero();
        assertThat(continuity.voidedWithoutDecision()).isZero();
        assertThat(continuity.unjustifiedGaps()).isZero();
        assertThat(continuity.hasIntegrityDefect()).isFalse();
        assertThat(continuity.issued()).isEqualTo(10);
        assertThat(continuity.inForce()).isEqualTo(10);
        assertThat(continuity.voided()).isZero();
        assertThat(continuity.documentsBeyondCounter()).isZero();
    }

    @Test
    void aVoidedNumberWithAnApprovedDecisionIsJustifiedAndNotAGap() {
        RangeContinuity continuity = RangeContinuity.of(range(CaiRangeStatus.ACTIVE, 5), TODAY, counts(5, 4, 1, 1, 5));

        assertThat(continuity.voided()).isOne();
        assertThat(continuity.justifiedVoided()).isOne();
        assertThat(continuity.voidedWithoutDecision()).isZero();
        assertThat(continuity.unjustifiedGaps()).isZero();
        assertThat(continuity.inForce()).as("only the issued and the credited are in force").isEqualTo(4);
    }

    @Test
    void aVoidedNumberWithoutAnApprovedDecisionIsAnUnjustifiedGap() {
        RangeContinuity continuity = RangeContinuity.of(range(CaiRangeStatus.ACTIVE, 5), TODAY, counts(5, 3, 2, 1, 5));

        assertThat(continuity.voidedWithoutDecision()).isOne();
        assertThat(continuity.unjustifiedGaps()).isOne();
        assertThat(continuity.hasIntegrityDefect()).isTrue();
    }

    @Test
    void aCounterAheadOfTheLastDocumentMakesEveryNumberOfTheDifferenceAnUnjustifiedGap() {
        // The counter says 10 were assigned but only 6 numbers have a document.
        RangeContinuity continuity = RangeContinuity.of(range(CaiRangeStatus.ACTIVE, 10), TODAY, counts(6, 6, 0, 0, 6));

        assertThat(continuity.missingNumbers()).isEqualTo(4);
        assertThat(continuity.unjustifiedGaps()).isEqualTo(4);
        assertThat(continuity.hasIntegrityDefect()).isTrue();
    }

    @Test
    void theMissingNumbersAndTheVoidedWithoutDecisionAddUp() {
        RangeContinuity continuity = RangeContinuity.of(range(CaiRangeStatus.ACTIVE, 10), TODAY, counts(7, 5, 2, 0, 7));

        assertThat(continuity.missingNumbers()).isEqualTo(3);
        assertThat(continuity.voidedWithoutDecision()).isEqualTo(2);
        assertThat(continuity.unjustifiedGaps()).isEqualTo(5);
    }

    @Test
    void aDocumentBeyondTheCounterIsAnIntegrityDefectThatIsNotAGap() {
        RangeContinuity continuity = RangeContinuity.of(range(CaiRangeStatus.ACTIVE, 3), TODAY, counts(5, 5, 0, 0, 3));

        assertThat(continuity.documentsBeyondCounter()).isEqualTo(2);
        assertThat(continuity.unjustifiedGaps()).isZero();
        assertThat(continuity.hasIntegrityDefect()).isTrue();
    }

    @Test
    void aRangeWithoutDocumentsHasNothingConsumedAndAllItsNumbersLeft() {
        RangeContinuity suspended = RangeContinuity.of(range(CaiRangeStatus.SUSPENDED, 0), TODAY, counts(0, 0, 0, 0, 0));

        assertThat(suspended.missingNumbers()).isZero();
        assertThat(suspended.unjustifiedGaps()).isZero();
        assertThat(suspended.unusedNumbers()).as("the whole range is unused").isEqualTo(100);
        assertThat(suspended.availableNumbers()).isZero();
        assertThat(suspended.authorizedNumbers()).isEqualTo(100);
    }

    @Test
    void theNumbersAfterTheCounterOfASuspendedOrExpiredRangeAreUnusedAndOfAnOpenOneAvailable() {
        assertThat(RangeContinuity.of(range(CaiRangeStatus.SUSPENDED, 40), TODAY, counts(40, 40, 0, 0, 40)).unusedNumbers())
                .isEqualTo(60);
        assertThat(RangeContinuity.of(range(CaiRangeStatus.EXPIRED, 40), TODAY, counts(40, 40, 0, 0, 40)).unusedNumbers())
                .isEqualTo(60);

        RangeContinuity active = RangeContinuity.of(range(CaiRangeStatus.ACTIVE, 40), TODAY, counts(40, 40, 0, 0, 40));
        assertThat(active.unusedNumbers()).as("an active range may still issue them").isZero();
        assertThat(active.availableNumbers()).isEqualTo(60);

        RangeContinuity pending = RangeContinuity.of(range(CaiRangeStatus.PENDING, 0), TODAY, counts(0, 0, 0, 0, 0));
        assertThat(pending.unusedNumbers()).isZero();
        assertThat(pending.availableNumbers()).isEqualTo(100);
    }

    @Test
    void aPendingOrActiveRangeWhoseDeadlinePassedIsShownExpiredAndItsRemainderIsUnused() {
        LocalDate overdue = TODAY.minusDays(1);

        RangeContinuity continuity = RangeContinuity.of(range(CaiRangeStatus.ACTIVE, 1, 100, 30, overdue), TODAY,
                counts(30, 30, 0, 0, 30));

        assertThat(continuity.status()).isEqualTo(CaiRangeStatus.EXPIRED);
        assertThat(continuity.unusedNumbers()).isEqualTo(70);
        assertThat(continuity.availableNumbers()).isZero();
    }

    @Test
    void aRangeExhaustedExactlyHasNothingUnusedNorAvailable() {
        RangeContinuity continuity = RangeContinuity.of(range(CaiRangeStatus.EXHAUSTED, 100), TODAY,
                counts(100, 100, 0, 0, 100));

        assertThat(continuity.unusedNumbers()).isZero();
        assertThat(continuity.availableNumbers()).isZero();
        assertThat(continuity.unjustifiedGaps()).isZero();
        assertThat(continuity.status()).isEqualTo(CaiRangeStatus.EXHAUSTED);
    }

    @Test
    void aRangeThatDoesNotStartAtOneCountsFromItsOwnFirstNumber() {
        RangeContinuity continuity = RangeContinuity.of(range(CaiRangeStatus.ACTIVE, 101, 200, 105, DEADLINE), TODAY,
                counts(5, 5, 0, 0, 5));

        assertThat(continuity.rangeFrom()).isEqualTo(101);
        assertThat(continuity.missingNumbers()).isZero();
        assertThat(continuity.availableNumbers()).isEqualTo(95);
        assertThat(continuity.authorizedNumbers()).isEqualTo(100);
    }

    @Test
    void theCarryOverOfTheRangeIsKeptAsItIs() {
        CaiRange source = range(CaiRangeStatus.ACTIVE, 10);

        RangeContinuity continuity = RangeContinuity.of(source, TODAY, counts(10, 10, 0, 0, 10));

        assertThat(continuity.rangeId()).isEqualTo(source.id());
        assertThat(continuity.cai()).isEqualTo("ABC-123");
        assertThat(continuity.documentType()).isEqualTo(FiscalDocumentType.INVOICE);
        assertThat(continuity.establishmentCode()).isEqualTo("001");
        assertThat(continuity.emissionPointCode()).isEqualTo("002");
        assertThat(continuity.rangeTo()).isEqualTo(100);
        assertThat(continuity.currentNumber()).isEqualTo(10);
        assertThat(continuity.authorizedOn()).isEqualTo(AUTHORIZED);
        assertThat(continuity.issuanceDeadline()).isEqualTo(DEADLINE);
    }

    @Test
    void countsThatContradictEachOtherAreRefused() {
        assertThatThrownBy(() -> counts(-1, 0, 0, 0, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> counts(5, 4, 0, 0, 5)).as("in force + voided = issued").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> counts(5, 3, 2, 3, 5)).as("justified <= voided").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> counts(5, 5, 0, 0, 6)).as("inside <= issued").isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> counts(5, 5, 0, 0, -1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> counts(5, 5, -1, 0, 5)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> counts(5, -1, 6, 0, 5)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> counts(5, 5, 0, -1, 5)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void documentsInsideTheCounterCannotExceedTheNumbersTheCounterCovers() {
        assertThatThrownBy(() -> RangeContinuity.of(range(CaiRangeStatus.ACTIVE, 3), TODAY, counts(4, 4, 0, 0, 4)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void aNumberIntervalHoldsAtLeastOneNumberAndCountsThemInclusively() {
        assertThat(new NumberInterval(7, 7).count()).isOne();
        assertThat(new NumberInterval(7, 11).count()).isEqualTo(5);
        assertThat(new NumberInterval(1, CaiRange.MAX_NUMBER).count()).isEqualTo(CaiRange.MAX_NUMBER);
        assertThatThrownBy(() -> new NumberInterval(0, 3)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NumberInterval(5, 4)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new NumberInterval(1, CaiRange.MAX_NUMBER + 1)).isInstanceOf(IllegalArgumentException.class);
    }
}
