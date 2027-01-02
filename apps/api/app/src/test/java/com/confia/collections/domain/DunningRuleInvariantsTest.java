package com.confia.collections.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.kernel.CurrencyCode;
import com.confia.kernel.Money;
import com.confia.kernel.Percentage;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/**
 * Every invariant the rule's own constructor guards (INV-49 to INV-54), one broken value at a time, so a row read back from the
 * database that breaks one is refused instead of being simulated.
 */
class DunningRuleInvariantsTest {

    private static final UUID REGISTRANT = UUID.randomUUID();
    private static final UUID APPROVER = UUID.randomUUID();
    private static final Instant T0 = Instant.parse("2027-02-20T15:00:00Z");
    private static final LocalDate FROM = LocalDate.of(2027, 3, 1);

    private static Money hnl(String amount) {
        return Money.of(amount, CurrencyCode.HNL);
    }

    /** The components of a valid rule, in record order, that each case changes in one place. */
    private static Object[] fixedPending() {
        return new Object[] {UUID.randomUUID(), 5, LateFeeType.FIXED, hnl("50.00"), null, hnl("200.00"), List.of(), FROM, null,
                DunningRuleStatus.PENDING, REGISTRANT, null, null, null, null, null, 0L, T0, T0};
    }

    private static Object[] percentagePending() {
        Object[] c = fixedPending();
        c[2] = LateFeeType.PERCENTAGE;
        c[3] = null;
        c[4] = Percentage.of("5");
        return c;
    }

    private static Object[] active() {
        Object[] c = fixedPending();
        c[9] = DunningRuleStatus.ACTIVE;
        c[11] = APPROVER;
        c[12] = T0;
        return c;
    }

    private static Object[] closed() {
        Object[] c = active();
        c[8] = FROM.plusDays(10);
        c[9] = DunningRuleStatus.CLOSED;
        c[13] = T0;
        return c;
    }

    private static Object[] discarded() {
        Object[] c = fixedPending();
        c[9] = DunningRuleStatus.DISCARDED;
        c[14] = APPROVER;
        c[15] = T0;
        return c;
    }

    @SuppressWarnings("unchecked")
    private static DunningRule build(Object[] c) {
        return new DunningRule((UUID) c[0], (int) c[1], (LateFeeType) c[2], (Money) c[3], (Percentage) c[4], (Money) c[5],
                (List<UUID>) c[6], (LocalDate) c[7], (LocalDate) c[8], (DunningRuleStatus) c[9], (UUID) c[10], (UUID) c[11],
                (Instant) c[12], (Instant) c[13], (UUID) c[14], (Instant) c[15], (long) c[16], (Instant) c[17],
                (Instant) c[18]);
    }

    private static Object[] with(Object[] base, int index, Object value) {
        Object[] c = Arrays.copyOf(base, base.length);
        c[index] = value;
        return c;
    }

    private static void refused(Object[] c) {
        assertThatThrownBy(() -> build(c)).isInstanceOf(InvalidDunningRuleValueException.class);
    }

    @Test
    void aValidRuleOfEveryStatusAndFeeTypeIsBuilt() {
        assertThat(build(fixedPending()).status()).isEqualTo(DunningRuleStatus.PENDING);
        assertThat(build(percentagePending()).percentage()).isEqualTo(Percentage.of("5"));
        assertThat(build(active()).activatedBy()).isEqualTo(APPROVER);
        assertThat(build(closed()).validTo()).isEqualTo(FROM.plusDays(10));
        assertThat(build(discarded()).discardedBy()).isEqualTo(APPROVER);
    }

    @Test
    void theGraceDaysTheFeeTypeTheCapTheStartAndTheVersionAreRequiredAndInRange() {
        refused(with(fixedPending(), 1, -1));
        refused(with(fixedPending(), 1, DunningRule.MAX_GRACE_DAYS + 1));
        assertThat(build(with(fixedPending(), 1, DunningRule.MAX_GRACE_DAYS)).graceDays()).isEqualTo(365);
        refused(with(fixedPending(), 2, null));
        refused(with(fixedPending(), 5, null));
        refused(with(fixedPending(), 7, null));
        refused(with(fixedPending(), 16, -1L));
    }

    @Test
    void theCapIsPositiveAndInWholeCents() {
        refused(with(fixedPending(), 5, hnl("0")));
        refused(with(fixedPending(), 5, hnl("-1.00")));
        refused(with(fixedPending(), 5, hnl("10.005")));
    }

    @Test
    void aFixedFeeIsPositiveInWholeCentsInTheCurrencyOfTheCapAndHasNoPercentage() {
        refused(with(fixedPending(), 3, null));
        refused(with(fixedPending(), 4, Percentage.of("5")));
        refused(with(fixedPending(), 3, hnl("0")));
        refused(with(fixedPending(), 3, hnl("10.001")));
        refused(with(fixedPending(), 3, Money.of("10.00", CurrencyCode.USD)));
    }

    @Test
    void aPercentageIsAboveZeroAndHasNoFixedFee() {
        refused(with(percentagePending(), 4, null));
        refused(with(percentagePending(), 3, hnl("10.00")));
        refused(with(percentagePending(), 4, Percentage.of(BigDecimal.ZERO)));
    }

    @Test
    void theExemptScholarshipsAreAListWithoutNullsUpToTheLimitAndAreKeptSortedWithoutRepeats() {
        refused(with(fixedPending(), 6, null));
        List<UUID> withNull = new ArrayList<>();
        withNull.add(null);
        refused(with(fixedPending(), 6, withNull));
        List<UUID> tooMany = new ArrayList<>();
        for (int i = 0; i <= DunningRule.MAX_EXEMPT_SCHOLARSHIPS; i++) {
            tooMany.add(UUID.randomUUID());
        }
        refused(with(fixedPending(), 6, tooMany));
        UUID one = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID other = UUID.fromString("00000000-0000-0000-0000-000000000001");
        assertThat(build(with(fixedPending(), 6, List.of(one, other, one))).exemptScholarshipIds()).containsExactly(other, one);
    }

    @Test
    void theValidityLiesInTheWindowAndNeverEndsBeforeItStarts() {
        refused(with(fixedPending(), 7, LocalDate.of(1999, 12, 31)));
        refused(with(fixedPending(), 7, LocalDate.of(2101, 1, 1)));
        refused(with(closed(), 8, FROM.minusDays(1)));
        refused(with(closed(), 8, LocalDate.of(2101, 1, 1)));
        assertThat(build(with(closed(), 8, FROM)).validTo()).isEqualTo(FROM);
    }

    @Test
    void onlyAClosedRuleHasAnEndAndAClosingInstant() {
        refused(with(active(), 8, FROM.plusDays(1)));
        refused(with(active(), 13, T0));
        refused(with(closed(), 8, null));
        refused(with(closed(), 13, null));
    }

    @Test
    void whoActivatedOrDiscardedGoesWithWhen() {
        refused(with(active(), 12, null));
        refused(with(fixedPending(), 12, T0));
        refused(with(discarded(), 15, null));
        refused(with(fixedPending(), 15, T0));
    }

    @Test
    void eachStatusHasOnlyTheTraceItsLifeCycleLeaves() {
        UnaryOperator<Object[]> activatedPending = c -> {
            Object[] d = with(c, 11, APPROVER);
            return with(d, 12, T0);
        };
        refused(activatedPending.apply(fixedPending()));
        refused(with(with(fixedPending(), 14, APPROVER), 15, T0));
        refused(with(active(), 11, REGISTRANT));
        refused(with(with(active(), 14, APPROVER), 15, T0));
        refused(with(closed(), 11, REGISTRANT));
        refused(with(with(closed(), 14, APPROVER), 15, T0));
        refused(activatedPending.apply(discarded()));
    }

    @Test
    void theStatusCodesRoundTripAndAnUnknownOneIsAValueError() {
        for (DunningRuleStatus status : DunningRuleStatus.values()) {
            assertThat(DunningRuleStatus.parse(status.code())).isEqualTo(status);
        }
        assertThatThrownBy(() -> DunningRuleStatus.parse("suspended")).isInstanceOf(InvalidDunningRuleValueException.class);
    }

    @Test
    void theAmountsOfAChargeAreInOneCurrency() {
        Money dollars = Money.of("1.00", CurrencyCode.USD);
        assertThatThrownBy(() -> new ChargeBalance(UUID.randomUUID(), "MENS", FROM, hnl("10.00"), dollars, hnl("0")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ChargeBalance(UUID.randomUUID(), "MENS", FROM, hnl("10.00"), hnl("0"), dollars))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
