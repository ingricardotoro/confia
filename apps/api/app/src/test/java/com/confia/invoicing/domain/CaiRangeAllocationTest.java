package com.confia.invoicing.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Taking the next correlative of a range (docs/cortes/invoicing-invoice-issuance.md, "Correlativo"; INV-26, INV-27). */
class CaiRangeAllocationTest {

    private static final Instant T0 = Instant.parse("2026-12-01T15:00:00Z");
    private static final Instant T1 = Instant.parse("2026-12-02T15:00:00Z");
    private static final LocalDate AUTHORIZED = LocalDate.of(2026, 11, 30);
    private static final LocalDate DEADLINE = LocalDate.of(2027, 11, 30);
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 2);
    private static final UUID REGISTRANT = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID APPROVER = UUID.fromString("00000000-0000-0000-0000-0000000000b2");

    private static CaiRange pending(long from, long to) {
        return CaiRange.register(UUID.randomUUID(), "A1B2C3-D4E5F6", "invoice", "001", "002", from, to, AUTHORIZED,
                DEADLINE, REGISTRANT, T0);
    }

    private static CaiRange active(long from, long to) {
        return pending(from, to).activate(APPROVER, TODAY, T0);
    }

    private static CaiRange withCurrent(CaiRange range, long current, CaiRangeStatus status) {
        return CaiRange.rehydrate(range.id(), range.cai(), range.documentType(), range.establishmentCode(),
                range.emissionPointCode(), range.rangeFrom(), range.rangeTo(), current, range.authorizedOn(),
                range.issuanceDeadline(), status, range.registeredBy(), range.activatedBy(), range.activatedAt(),
                range.suspendedBy(), range.suspendedAt(), range.suspensionReason(), range.version(), range.createdAt(),
                range.updatedAt());
    }

    @Test
    void theFirstNumberOfAnUnusedRangeIsItsLowerBoundAndTheRangeStaysActive() {
        CaiRange range = active(500, 1500);

        CaiRangeAllocation taken = range.allocate(TODAY, T1);

        assertThat(taken.number()).isEqualTo(500);
        assertThat(taken.range().currentNumber()).isEqualTo(500);
        assertThat(taken.range().status()).isEqualTo(CaiRangeStatus.ACTIVE);
        assertThat(taken.range().version()).isEqualTo(range.version() + 1);
        assertThat(taken.range().updatedAt()).isEqualTo(T1);
    }

    @Test
    void aMiddleNumberIsTheCurrentOnePlusOneAndWhatTheSarAuthorizedStaysTheSame() {
        CaiRange range = withCurrent(active(1, 1000), 41, CaiRangeStatus.ACTIVE);

        CaiRangeAllocation taken = range.allocate(TODAY, T1);

        assertThat(taken.number()).isEqualTo(42);
        CaiRange next = taken.range();
        assertThat(next.currentNumber()).isEqualTo(42);
        assertThat(next.id()).isEqualTo(range.id());
        assertThat(next.cai()).isEqualTo(range.cai());
        assertThat(next.rangeFrom()).isEqualTo(1);
        assertThat(next.rangeTo()).isEqualTo(1000);
        assertThat(next.issuanceDeadline()).isEqualTo(DEADLINE);
        assertThat(next.activatedBy()).isEqualTo(APPROVER);
        assertThat(next.registeredBy()).isEqualTo(REGISTRANT);
    }

    @Test
    void takingTheLastNumberMovesTheRangeToExhaustedAndTheOneBeforeItDoesNot() {
        CaiRange range = withCurrent(active(1, 10), 8, CaiRangeStatus.ACTIVE);

        CaiRangeAllocation nineth = range.allocate(TODAY, T1);
        assertThat(nineth.number()).isEqualTo(9);
        assertThat(nineth.range().status()).isEqualTo(CaiRangeStatus.ACTIVE);

        CaiRangeAllocation last = nineth.range().allocate(TODAY, T1);
        assertThat(last.number()).isEqualTo(10);
        assertThat(last.range().currentNumber()).isEqualTo(10);
        assertThat(last.range().status()).isEqualTo(CaiRangeStatus.EXHAUSTED);
    }

    @Test
    void aRangeOfASingleNumberIsExhaustedByItsOnlyNumber() {
        CaiRangeAllocation only = active(7, 7).allocate(TODAY, T1);

        assertThat(only.number()).isEqualTo(7);
        assertThat(only.range().status()).isEqualTo(CaiRangeStatus.EXHAUSTED);
    }

    @Test
    void anExhaustedRangeRefusesAnotherNumberWithItsOwnError() {
        CaiRange exhausted = withCurrent(active(1, 10), 10, CaiRangeStatus.EXHAUSTED);

        assertThatThrownBy(() -> exhausted.allocate(TODAY, T1)).isInstanceOf(CaiRangeExhaustedException.class);
    }

    @Test
    void anActiveRangeWhoseCounterAlreadyReachedTheEndIsExhaustedNotNotActive() {
        CaiRange inconsistent = withCurrent(active(1, 10), 10, CaiRangeStatus.ACTIVE);

        assertThatThrownBy(() -> inconsistent.allocate(TODAY, T1)).isInstanceOf(CaiRangeExhaustedException.class);
    }

    @Test
    void aPendingSuspendedOrStoredExpiredRangeIsNotActive() {
        CaiRange pending = pending(1, 10);
        CaiRange suspended = active(1, 10).suspend(APPROVER, "authorization withdrawn", T1);
        CaiRange expired = withCurrent(active(1, 10), 3, CaiRangeStatus.EXPIRED);

        for (CaiRange range : new CaiRange[] {pending, suspended, expired}) {
            assertThatThrownBy(() -> range.allocate(TODAY, T1)).as(range.status().code())
                    .isInstanceOf(CaiRangeNotActiveException.class);
        }
    }

    @Test
    void theDeadlineDayItselfIsValidAndTheNextDayIsRefused() {
        CaiRange range = active(1, 10);

        assertThat(range.allocate(DEADLINE, T1).number()).isEqualTo(1);
        assertThatThrownBy(() -> range.allocate(DEADLINE.plusDays(1), T1))
                .isInstanceOf(CaiRangeDeadlinePassedException.class);
    }

    @Test
    void theStatusIsCheckedBeforeTheEndOfTheRangeAndTheEndBeforeTheDeadline() {
        CaiRange suspendedAndLate = active(1, 10).suspend(APPROVER, "authorization withdrawn", T1);
        assertThatThrownBy(() -> suspendedAndLate.allocate(DEADLINE.plusDays(1), T1))
                .isInstanceOf(CaiRangeNotActiveException.class);

        CaiRange atTheEndAndLate = withCurrent(active(1, 10), 10, CaiRangeStatus.ACTIVE);
        assertThatThrownBy(() -> atTheEndAndLate.allocate(DEADLINE.plusDays(1), T1))
                .isInstanceOf(CaiRangeExhaustedException.class);
    }

    @Test
    void allocationNeverMutatesTheOriginalRange() {
        CaiRange range = active(1, 10);

        range.allocate(TODAY, T1);

        assertThat(range.currentNumber()).isZero();
        assertThat(range.status()).isEqualTo(CaiRangeStatus.ACTIVE);
    }

    @Test
    void theInstantOfTheLastChangeNeverGoesBackWhenTheClockSteppedBack() {
        CaiRange range = active(1, 10);

        CaiRangeAllocation taken = range.allocate(TODAY, T0.minusSeconds(60));

        assertThat(taken.range().updatedAt()).isEqualTo(range.updatedAt());
    }

    @Test
    void theDomainErrorsHaveTheirOwnStableCodes() {
        assertThat(new CaiRangeNotActiveException().code()).isEqualTo("cai-range-not-active");
        assertThat(new CaiRangeExhaustedException().code()).isEqualTo("cai-range-exhausted");
        assertThat(new CaiRangeDeadlinePassedException().code()).isEqualTo("cai-range-deadline-passed");
    }

    @Test
    void anAllocationMustMatchItsRange() {
        CaiRange range = active(1, 10);
        assertThatThrownBy(() -> new CaiRangeAllocation(5, range)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CaiRangeAllocation(0, range)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CaiRangeAllocation(1, null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void requiresTodayAndTheInstant() {
        CaiRange range = active(1, 10);
        assertThatThrownBy(() -> range.allocate(null, T1)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> range.allocate(TODAY, null)).isInstanceOf(NullPointerException.class);
    }
}
