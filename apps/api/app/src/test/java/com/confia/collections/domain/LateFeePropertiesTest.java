package com.confia.collections.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.confia.kernel.CurrencyCode;
import com.confia.kernel.Money;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The properties of the late fee over any rule, balance and day (INV-50, INV-51, INV-52). */
class LateFeePropertiesTest {

    private static final Instant T0 = Instant.parse("2027-01-04T15:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2027, 1, 4);
    private static final UUID REGISTRANT = UUID.fromString("00000000-0000-0000-0000-0000000000a1");

    private record Case(DunningRule rule, ChargeBalance charge, LocalDate cutoff) {
    }

    @Provide
    Arbitrary<Case> cases() {
        Arbitrary<Integer> grace = Arbitraries.integers().between(0, 60);
        Arbitrary<Boolean> fixed = Arbitraries.of(true, false);
        Arbitrary<Long> feeCents = Arbitraries.longs().between(1, 10_000_000L);
        Arbitrary<Long> capCents = Arbitraries.longs().between(1, 500_000L);
        Arbitrary<Integer> percentTenThousandths = Arbitraries.integers().between(1, 1_000_000);
        Arbitrary<Long> totalCents = Arbitraries.longs().between(0, 100_000_000L);
        Arbitrary<Long> paidCents = Arbitraries.longs().between(0, 120_000_000L);
        Arbitrary<Integer> dueOffset = Arbitraries.integers().between(-400, 400);
        Arbitrary<Integer> cutoffOffset = Arbitraries.integers().between(-100, 700);
        return Combinators.combine(grace, fixed, feeCents, capCents, percentTenThousandths, totalCents, paidCents, dueOffset)
                .as((g, isFixed, fee, cap, pct, total, paid, due) -> new Object[] {g, isFixed, fee, cap, pct, total, paid, due})
                .flatMap(parts -> cutoffOffset.map(offset -> build(parts, offset)));
    }

    private static Case build(Object[] p, int cutoffOffset) {
        int grace = (Integer) p[0];
        boolean isFixed = (Boolean) p[1];
        String capText = BigDecimal.valueOf((Long) p[3], 2).toPlainString();
        DunningRule rule = isFixed
                ? DunningRule.register(UUID.randomUUID(), grace, "fixed", BigDecimal.valueOf((Long) p[2], 2).toPlainString(), null,
                        capText, "HNL", List.of(), TODAY, REGISTRANT, TODAY, T0)
                : DunningRule.register(UUID.randomUUID(), grace, "percentage", null,
                        BigDecimal.valueOf((Integer) p[4], 4).toPlainString(), capText, "HNL", List.of(), TODAY, REGISTRANT,
                        TODAY, T0);
        LocalDate dueOn = TODAY.plusDays((Integer) p[7]);
        ChargeBalance charge = new ChargeBalance(UUID.randomUUID(), "X", dueOn,
                Money.of(BigDecimal.valueOf((Long) p[5], 2), CurrencyCode.HNL),
                Money.of(BigDecimal.valueOf((Long) p[6], 2), CurrencyCode.HNL), Money.zero(CurrencyCode.HNL));
        return new Case(rule, charge, dueOn.plusDays(cutoffOffset));
    }

    @Property
    void theFeeIsNeverNegativeNeverAboveTheCapAndAlwaysWholeCents(@ForAll("cases") Case c) {
        LateFeeLine line = LateFeeCalculation.line(c.rule(), c.charge(), c.cutoff(), Set.of());

        assertThat(line.fee().isNegative()).isFalse();
        assertThat(line.fee().isGreaterThan(c.rule().cap())).isFalse();
        assertThat(line.fee().roundToMinorUnit(RoundingMode.UNNECESSARY)).isEqualTo(line.fee());
    }

    @Property
    void aFeeOnlyExistsForAnOverdueChargeWithABalanceAfterTheGrace(@ForAll("cases") Case c) {
        LateFeeLine line = LateFeeCalculation.line(c.rule(), c.charge(), c.cutoff(), Set.of());

        boolean overdue = c.charge().dueOn().isBefore(c.cutoff());
        boolean owes = c.charge().pending().isPositive();
        boolean pastGrace = ChronoUnit.DAYS.between(c.charge().dueOn(), c.cutoff()) > c.rule().graceDays();
        assertThat(line.status() == LateFeeStatus.FEE).isEqualTo(overdue && owes && pastGrace);
        if (line.status() != LateFeeStatus.FEE) {
            assertThat(line.fee().isZero()).isTrue();
        }
    }

    @Property
    void theSameInputsGiveTheSameLine(@ForAll("cases") Case c) {
        assertThat(LateFeeCalculation.line(c.rule(), c.charge(), c.cutoff(), Set.of()))
                .isEqualTo(LateFeeCalculation.line(c.rule(), c.charge(), c.cutoff(), Set.of()));
    }

    @Property
    void theFeeIsAppliedOnceSoALaterCutoffNeverChangesAFeeThatAlreadyApplies(@ForAll("cases") Case c) {
        LateFeeLine now = LateFeeCalculation.line(c.rule(), c.charge(), c.cutoff(), Set.of());
        LateFeeLine later = LateFeeCalculation.line(c.rule(), c.charge(), c.cutoff().plusDays(30), Set.of());

        if (now.status() == LateFeeStatus.FEE) {
            assertThat(later.fee()).isEqualTo(now.fee());
        }
    }
}
