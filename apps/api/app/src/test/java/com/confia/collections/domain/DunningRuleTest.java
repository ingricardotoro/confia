package com.confia.collections.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.kernel.CurrencyCode;
import com.confia.kernel.Money;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;

/** Registering, activating, closing and discarding a late-fee rule (docs/cortes/collections-dunning-rules.md; INV-49 to INV-54). */
class DunningRuleTest {

    private static final Instant T0 = Instant.parse("2027-01-04T15:00:00Z");
    private static final Instant T1 = Instant.parse("2027-01-05T15:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2027, 1, 4);
    private static final UUID REGISTRANT = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID APPROVER = UUID.fromString("00000000-0000-0000-0000-0000000000b2");
    private static final UUID SCHOLARSHIP_B = UUID.fromString("00000000-0000-0000-0000-00000000000b");
    private static final UUID SCHOLARSHIP_A = UUID.fromString("00000000-0000-0000-0000-00000000000a");

    private static DunningRule fixed(LocalDate from) {
        return DunningRule.register(UUID.randomUUID(), 5, "fixed", "50.00", null, "200.00", "HNL", List.of(), from, REGISTRANT,
                TODAY, T0);
    }

    private static DunningRule percentage(String percentage, String cap) {
        return DunningRule.register(UUID.randomUUID(), 3, "percentage", null, percentage, cap, "HNL", List.of(), TODAY,
                REGISTRANT, TODAY, T0);
    }

    private static DunningRule register(int grace, String type, String fee, String percentage, String cap, String currency,
            List<UUID> exempt, LocalDate from) {
        return DunningRule.register(UUID.randomUUID(), grace, type, fee, percentage, cap, currency, exempt, from, REGISTRANT,
                TODAY, T0);
    }

    private static void assertInvalid(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOf(InvalidDunningRuleValueException.class).extracting("code")
                .isEqualTo("validation-failed");
    }

    // --- Registering ---

    @Test
    void aRegisteredFixedRuleIsPendingAtVersionZeroWithItsTerms() {
        DunningRule rule = register(5, "fixed", "50", null, "200.5", "HNL",
                List.of(SCHOLARSHIP_B, SCHOLARSHIP_A, SCHOLARSHIP_B), TODAY.plusDays(2));

        assertThat(rule.status()).isEqualTo(DunningRuleStatus.PENDING);
        assertThat(rule.version()).isZero();
        assertThat(rule.graceDays()).isEqualTo(5);
        assertThat(rule.feeType()).isEqualTo(LateFeeType.FIXED);
        assertThat(rule.fixedFee()).isEqualTo(Money.of("50.00", CurrencyCode.HNL));
        assertThat(rule.percentage()).isNull();
        assertThat(rule.cap()).isEqualTo(Money.of("200.50", CurrencyCode.HNL));
        assertThat(rule.currency()).isEqualTo(CurrencyCode.HNL);
        assertThat(rule.exemptScholarshipIds()).as("sorted, without repetition").containsExactly(SCHOLARSHIP_A, SCHOLARSHIP_B);
        assertThat(rule.validFrom()).isEqualTo(TODAY.plusDays(2));
        assertThat(rule.validTo()).isNull();
        assertThat(rule.registeredBy()).isEqualTo(REGISTRANT);
        assertThat(rule.activatedBy()).isNull();
        assertThat(rule.createdAt()).isEqualTo(T0);
        assertThat(rule.updatedAt()).isEqualTo(T0);
    }

    @Test
    void aRegisteredPercentageRuleKeepsFourDecimalsAndNoFixedFee() {
        DunningRule rule = percentage("2.5", "300");

        assertThat(rule.feeType()).isEqualTo(LateFeeType.PERCENTAGE);
        assertThat(rule.percentage().toPlainString()).isEqualTo("2.5000");
        assertThat(rule.fixedFee()).isNull();
    }

    @Test
    void theBoundsOfTheGraceDaysAreZeroAndAYear() {
        assertThat(register(0, "fixed", "1", null, "1", "HNL", List.of(), TODAY).graceDays()).isZero();
        assertThat(register(365, "fixed", "1", null, "1", "HNL", List.of(), TODAY).graceDays()).isEqualTo(365);
        assertInvalid(() -> register(-1, "fixed", "1", null, "1", "HNL", List.of(), TODAY));
        assertInvalid(() -> register(366, "fixed", "1", null, "1", "HNL", List.of(), TODAY));
    }

    @Test
    void thePercentageIsAboveZeroAndAtMostOneHundredWithFourDecimals() {
        assertThat(percentage("100", "10").percentage().toPlainString()).isEqualTo("100.0000");
        assertThat(percentage("0.0001", "10").percentage().toPlainString()).isEqualTo("0.0001");
        for (String bad : List.of("0", "0.0000", "100.0001", "101", "-1", "1.00001", "abc", "")) {
            assertInvalid(() -> percentage(bad, "10"));
        }
    }

    @Test
    void theFixedFeeAndTheCapAreAboveZeroAndWholeCents() {
        for (String bad : List.of("0", "-5", "1.005", "abc")) {
            assertInvalid(() -> register(1, "fixed", bad, null, "10", "HNL", List.of(), TODAY));
            assertInvalid(() -> register(1, "fixed", "5", null, bad, "HNL", List.of(), TODAY));
        }
    }

    @Test
    void aRuleCarriesExactlyTheFeeOfItsType() {
        assertInvalid(() -> register(1, "fixed", null, null, "10", "HNL", List.of(), TODAY));
        assertInvalid(() -> register(1, "fixed", "5", "2", "10", "HNL", List.of(), TODAY));
        assertInvalid(() -> register(1, "percentage", null, null, "10", "HNL", List.of(), TODAY));
        assertInvalid(() -> register(1, "percentage", "5", "2", "10", "HNL", List.of(), TODAY));
        assertInvalid(() -> register(1, "weekly", "5", null, "10", "HNL", List.of(), TODAY));
    }

    @Test
    void theCurrencyIsOneOfTheEnabledOnesAndTheStartIsNeverInThePast() {
        assertThat(register(1, "fixed", "5", null, "10", "USD", List.of(), TODAY).currency()).isEqualTo(CurrencyCode.USD);
        assertInvalid(() -> register(1, "fixed", "5", null, "10", "EUR", List.of(), TODAY));
        assertInvalid(() -> register(1, "fixed", "5", null, "10", "hnl", List.of(), TODAY));
        assertInvalid(() -> register(1, "fixed", "5", null, "10", "HNL", List.of(), TODAY.minusDays(1)));
        assertInvalid(() -> register(1, "fixed", "5", null, "10", "HNL", List.of(), LocalDate.of(2101, 1, 1)));
        assertInvalid(() -> register(1, "fixed", "5", null, "10", "HNL", List.of(), null));
    }

    @Test
    void atMostFiftyExemptScholarships() {
        List<UUID> fifty = IntStream.range(0, 50).mapToObj(i -> UUID.randomUUID()).toList();
        List<UUID> fiftyOne = IntStream.range(0, 51).mapToObj(i -> UUID.randomUUID()).toList();

        assertThat(register(1, "fixed", "5", null, "10", "HNL", fifty, TODAY).exemptScholarshipIds()).hasSize(50);
        assertInvalid(() -> register(1, "fixed", "5", null, "10", "HNL", fiftyOne, TODAY));
    }

    // --- Activating ---

    @Test
    void anotherPersonActivatesAPendingRuleAndTheTermsDoNotMove() {
        DunningRule pending = fixed(TODAY);

        DunningRule active = pending.activate(APPROVER, TODAY, T1);

        assertThat(active.status()).isEqualTo(DunningRuleStatus.ACTIVE);
        assertThat(active.activatedBy()).isEqualTo(APPROVER);
        assertThat(active.activatedAt()).isEqualTo(T1);
        assertThat(active.registeredBy()).isEqualTo(REGISTRANT);
        assertThat(active.version()).isEqualTo(1);
        assertThat(active.updatedAt()).isEqualTo(T1);
        assertThat(active.createdAt()).isEqualTo(T0);
        assertThat(active.id()).isEqualTo(pending.id());
        assertThat(active.graceDays()).isEqualTo(pending.graceDays());
        assertThat(active.fixedFee()).isEqualTo(pending.fixedFee());
        assertThat(active.cap()).isEqualTo(pending.cap());
        assertThat(active.validFrom()).isEqualTo(pending.validFrom());
        assertThat(pending.status()).as("the original value is untouched").isEqualTo(DunningRuleStatus.PENDING);
    }

    @Test
    void theRegistrantCannotActivateTheirOwnRule() {
        assertThatThrownBy(() -> fixed(TODAY).activate(REGISTRANT, TODAY, T1))
                .isInstanceOf(DunningRuleSelfActivationException.class)
                .extracting("code").isEqualTo("self-approval-forbidden");
    }

    @Test
    void aRuleThatStartsBeforeTodayCannotBeActivatedButOneThatStartsTodayOrLaterCan() {
        DunningRule starts = fixed(TODAY.plusDays(2));

        assertThat(starts.activate(APPROVER, TODAY.plusDays(2), T1).status()).as("starts today").isEqualTo(DunningRuleStatus.ACTIVE);
        assertThat(starts.activate(APPROVER, TODAY, T1).status()).as("starts later").isEqualTo(DunningRuleStatus.ACTIVE);
        assertThatThrownBy(() -> starts.activate(APPROVER, TODAY.plusDays(3), T1))
                .isInstanceOf(DunningRuleStartPassedException.class);
    }

    @Test
    void onlyAPendingRuleIsActivatedAndTheStatusIsCheckedBeforeTheDualControl() {
        DunningRule active = fixed(TODAY).activate(APPROVER, TODAY, T1);
        DunningRule discarded = fixed(TODAY).discard(REGISTRANT, T1);

        assertThatThrownBy(() -> active.activate(REGISTRANT, TODAY, T1)).isInstanceOf(InvalidDunningRuleStateException.class);
        assertThatThrownBy(() -> discarded.activate(APPROVER, TODAY, T1)).isInstanceOf(InvalidDunningRuleStateException.class);
    }

    // --- Closing the rule that is replaced ---

    @Test
    void theRuleInForceIsClosedTheDayBeforeTheNewOneStarts() {
        DunningRule current = fixed(TODAY).activate(APPROVER, TODAY, T1);
        DunningRule successor = fixed(TODAY.plusDays(10));

        DunningRule closed = current.closedBefore(successor, T1.plusSeconds(60));

        assertThat(closed.status()).isEqualTo(DunningRuleStatus.CLOSED);
        assertThat(closed.validTo()).isEqualTo(TODAY.plusDays(9));
        assertThat(closed.closedAt()).isEqualTo(T1.plusSeconds(60));
        assertThat(closed.activatedBy()).isEqualTo(APPROVER);
        assertThat(closed.version()).isEqualTo(2);
        assertThat(closed.graceDays()).isEqualTo(current.graceDays());
    }

    @Test
    void aSuccessorThatStartsOnOrBeforeTheStartOfTheRuleInForceIsRefused() {
        DunningRule current = fixed(TODAY.plusDays(5)).activate(APPROVER, TODAY, T1);

        assertThatThrownBy(() -> current.closedBefore(fixed(TODAY.plusDays(5)), T1))
                .isInstanceOf(DunningRuleStartNotAfterActiveException.class);
        assertThatThrownBy(() -> current.closedBefore(fixed(TODAY.plusDays(2)), T1))
                .isInstanceOf(DunningRuleStartNotAfterActiveException.class);
        assertThat(current.closedBefore(fixed(TODAY.plusDays(6)), T1).validTo())
                .as("a successor one day later leaves the rule one day: its own start")
                .isEqualTo(TODAY.plusDays(5));
    }

    @Test
    void onlyTheActiveRuleIsClosed() {
        assertThatThrownBy(() -> fixed(TODAY).closedBefore(fixed(TODAY.plusDays(1)), T1))
                .isInstanceOf(InvalidDunningRuleStateException.class);
    }

    // --- Discarding ---

    @Test
    void aPendingRuleIsDiscardedByAnyoneAndThereIsNoWayBack() {
        DunningRule discarded = fixed(TODAY).discard(APPROVER, T1);

        assertThat(discarded.status()).isEqualTo(DunningRuleStatus.DISCARDED);
        assertThat(discarded.discardedBy()).isEqualTo(APPROVER);
        assertThat(discarded.discardedAt()).isEqualTo(T1);
        assertThat(discarded.version()).isEqualTo(1);
        assertThatThrownBy(() -> discarded.discard(APPROVER, T1)).isInstanceOf(InvalidDunningRuleStateException.class);
        assertThatThrownBy(() -> fixed(TODAY).activate(APPROVER, TODAY, T1).discard(APPROVER, T1))
                .isInstanceOf(InvalidDunningRuleStateException.class);
    }

    @Test
    void onlyAPendingOrActiveRuleCanBeSimulated() {
        DunningRule pending = fixed(TODAY);
        DunningRule active = pending.activate(APPROVER, TODAY, T1);

        assertThat(pending.simulable()).isTrue();
        assertThat(active.simulable()).isTrue();
        assertThat(active.closedBefore(fixed(TODAY.plusDays(1)), T1).simulable()).isFalse();
        assertThat(pending.discard(APPROVER, T1).simulable()).isFalse();
    }

    // --- The life cycle as the database holds it ---

    @Test
    void aRuleAsTheDatabaseHoldsItIsCheckedLikeANewOne() {
        DunningRule p = fixed(TODAY);
        assertInvalid(() -> DunningRule.rehydrate(p.id(), 5, LateFeeType.FIXED, p.fixedFee(), null, p.cap(), List.of(), TODAY,
                null, DunningRuleStatus.ACTIVE, REGISTRANT, REGISTRANT, T1, null, null, null, 1, T0, T1));
        assertInvalid(() -> DunningRule.rehydrate(p.id(), 5, LateFeeType.FIXED, p.fixedFee(), null, p.cap(), List.of(), TODAY,
                TODAY, DunningRuleStatus.ACTIVE, REGISTRANT, APPROVER, T1, null, null, null, 1, T0, T1));
        assertInvalid(() -> DunningRule.rehydrate(p.id(), 5, LateFeeType.FIXED, p.fixedFee(), null, p.cap(), List.of(), TODAY,
                null, DunningRuleStatus.CLOSED, REGISTRANT, APPROVER, T1, T1, null, null, 2, T0, T1));
        assertInvalid(() -> DunningRule.rehydrate(p.id(), 5, LateFeeType.FIXED, p.fixedFee(), null, p.cap(), List.of(), TODAY,
                null, DunningRuleStatus.DISCARDED, REGISTRANT, null, null, null, null, null, 1, T0, T1));
        assertThat(DunningRule.rehydrate(p.id(), 5, LateFeeType.FIXED, p.fixedFee(), null, p.cap(), List.of(), TODAY,
                TODAY.plusDays(3), DunningRuleStatus.CLOSED, REGISTRANT, APPROVER, T1, T1, null, null, 2, T0, T1).status())
                .isEqualTo(DunningRuleStatus.CLOSED);
    }

    @Test
    void theLastChangeNeverGoesBackInTime() {
        assertThat(fixed(TODAY).activate(APPROVER, TODAY, T0.minusSeconds(10)).updatedAt()).isEqualTo(T0);
    }
}
