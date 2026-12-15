package com.confia.charges.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.kernel.CurrencyCode;
import com.confia.kernel.Money;
import com.confia.kernel.Percentage;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The rules of the request for a manual charge (docs/cortes/charges-manual-charges.md): what it takes to open one, the tax and the
 * total it carries, the 72 hours, the second person, and the terms that the approval must find again. Every amount is fictional.
 */
class ManualChargeRequestTest {

    private static final UUID STUDENT = UUID.randomUUID();
    private static final UUID CONCEPT = UUID.randomUUID();
    private static final UUID REQUESTER = UUID.randomUUID();
    private static final UUID APPROVER = UUID.randomUUID();
    private static final Instant REQUESTED = Instant.parse("2027-02-10T18:00:00Z");
    private static final LocalDate FEBRUARY = LocalDate.parse("2027-02-01");
    private static final LocalDate DUE = LocalDate.parse("2027-02-15");
    private static final ManualChargeReason REASON = ManualChargeReason.of("Reposicion de carne de estudiante");
    private static final String HASH = "a".repeat(64);
    private static final UUID RATE = UUID.randomUUID();
    private static final UUID RATE_PERIOD = UUID.randomUUID();

    private static Money hnl(String amount) {
        return Money.of(amount, CurrencyCode.HNL);
    }

    private static ChargeTax taxOf(String percent, Money base) {
        TaxRateInfo rate = new TaxRateInfo(RATE, true, List.of(new TaxRateInfo.Validity(RATE_PERIOD,
                Percentage.of(percent), LocalDate.parse("2027-01-01"), null)));
        return ChargeTax.taxable(rate, FEBRUARY, base);
    }

    private static ManualChargeRequest open(Money base, ChargeTax tax) {
        return ManualChargeRequest.open(UUID.randomUUID(), STUDENT, CONCEPT, "FINE", FEBRUARY, DUE, base, tax, REASON,
                REQUESTER, REQUESTED, "key-1", HASH);
    }

    private static ManualChargeRequest pending() {
        Money base = hnl("500.00");
        return open(base, taxOf("15", base));
    }

    // --- Opening a request ---

    @Test
    void theTotalIsTheBasePlusTheTaxWithNoDiscountAndTheTaxIsRoundedOnceHalfUp() {
        Money base = hnl("500.00");

        ManualChargeRequest request = open(base, taxOf("15", base));

        assertThat(request.amounts().base()).isEqualTo(hnl("500.00"));
        assertThat(request.amounts().discount()).isEqualTo(hnl("0.00"));
        assertThat(request.amounts().tax()).isEqualTo(hnl("75.00"));
        assertThat(request.amounts().total()).isEqualTo(hnl("575.00"));
        assertThat(request.period().start()).isEqualTo(FEBRUARY);
        assertThat(request.period().end()).isEqualTo(LocalDate.parse("2027-02-28"));
        assertThat(request.period().label()).isEqualTo("2027-02");
        assertThat(request.currency()).isEqualTo(CurrencyCode.HNL);
    }

    @Test
    void aTaxOfAHalfCentIsRoundedUpAndAConceptThatIsNotTaxableHasNone() {
        Money base = hnl("0.10");

        ManualChargeRequest rounded = open(base, taxOf("15", base));
        ManualChargeRequest untaxed = open(hnl("500.00"), ChargeTax.none(CurrencyCode.HNL));

        // 0.10 * 15 % = 0.015, which is a half cent: HALF_UP gives 0.02.
        assertThat(rounded.amounts().tax()).isEqualTo(hnl("0.02"));
        assertThat(rounded.amounts().total()).isEqualTo(hnl("0.12"));
        assertThat(untaxed.amounts().tax().isZero()).isTrue();
        assertThat(untaxed.amounts().total()).isEqualTo(hnl("500.00"));
        assertThat(untaxed.tax().taxable()).isFalse();
    }

    @Test
    void aChargeInDollarsIsAccepted() {
        Money base = Money.of("20.00", CurrencyCode.USD);

        ManualChargeRequest request = open(base, ChargeTax.none(CurrencyCode.USD));

        assertThat(request.currency()).isEqualTo(CurrencyCode.USD);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.00", "-1.00", "10.001", "0.005"})
    void aBaseThatIsZeroNegativeOrBeyondTheMinorUnitIsRefused(String amount) {
        Money base = hnl(amount);

        assertThatThrownBy(() -> open(base, ChargeTax.none(CurrencyCode.HNL)))
                .isInstanceOf(InvalidChargesValueException.class);
    }

    @Test
    void aTaxInAnotherCurrencyThanTheBaseIsRefused() {
        assertThatThrownBy(() -> open(hnl("10.00"), ChargeTax.none(CurrencyCode.USD)))
                .isInstanceOf(InvalidChargesValueException.class);
    }

    @Test
    void theMonthMustStartOnTheFirstDay() {
        assertThatThrownBy(() -> ManualChargeRequest.open(UUID.randomUUID(), STUDENT, CONCEPT, "FINE",
                LocalDate.parse("2027-02-02"), DUE, hnl("10.00"), ChargeTax.none(CurrencyCode.HNL), REASON, REQUESTER,
                REQUESTED, "key-1", HASH)).isInstanceOf(InvalidChargesValueException.class);
    }

    @Test
    void theDueDateIsBetweenTheFirstDayOfTheMonthAndTwentyEightDaysAfterItsLastDay() {
        Money base = hnl("10.00");
        ChargeTax none = ChargeTax.none(CurrencyCode.HNL);

        ManualChargeRequest first = ManualChargeRequest.open(UUID.randomUUID(), STUDENT, CONCEPT, "FINE", FEBRUARY, FEBRUARY,
                base, none, REASON, REQUESTER, REQUESTED, "key-1", HASH);
        // 28 days after 2027-02-28 is 2027-03-28.
        ManualChargeRequest last = ManualChargeRequest.open(UUID.randomUUID(), STUDENT, CONCEPT, "FINE", FEBRUARY,
                LocalDate.parse("2027-03-28"), base, none, REASON, REQUESTER, REQUESTED, "key-1", HASH);

        assertThat(first.period().dueOn()).isEqualTo(FEBRUARY);
        assertThat(last.period().dueOn()).isEqualTo(LocalDate.parse("2027-03-28"));
        assertThatThrownBy(() -> ManualChargeRequest.open(UUID.randomUUID(), STUDENT, CONCEPT, "FINE", FEBRUARY,
                LocalDate.parse("2027-03-29"), base, none, REASON, REQUESTER, REQUESTED, "key-1", HASH))
                .isInstanceOf(InvalidChargesValueException.class);
        assertThatThrownBy(() -> ManualChargeRequest.open(UUID.randomUUID(), STUDENT, CONCEPT, "FINE", FEBRUARY,
                LocalDate.parse("2027-01-31"), base, none, REASON, REQUESTER, REQUESTED, "key-1", HASH))
                .isInstanceOf(InvalidChargesValueException.class);
    }

    @Test
    void theMonthIsInsideTheWindowOfTheDatabase() {
        assertThatThrownBy(() -> ManualChargeRequest.open(UUID.randomUUID(), STUDENT, CONCEPT, "FINE",
                LocalDate.parse("1999-12-01"), LocalDate.parse("1999-12-05"), hnl("10.00"),
                ChargeTax.none(CurrencyCode.HNL), REASON, REQUESTER, REQUESTED, "key-1", HASH))
                .isInstanceOf(InvalidChargesValueException.class);
        assertThatThrownBy(() -> ManualChargeRequest.open(UUID.randomUUID(), STUDENT, CONCEPT, "FINE",
                LocalDate.parse("2101-01-01"), LocalDate.parse("2101-01-05"), hnl("10.00"),
                ChargeTax.none(CurrencyCode.HNL), REASON, REQUESTER, REQUESTED, "key-1", HASH))
                .isInstanceOf(InvalidChargesValueException.class);
    }

    @Test
    void aRequestBuiltDirectlyNeverCarriesADiscountNorATaxThatIsNotTheOneOfItsAmounts() {
        Money base = hnl("500.00");
        ChargeTax tax = taxOf("15", base);
        AccrualPeriod period = ManualChargeRequest.periodOf(FEBRUARY, DUE);
        ChargeAmounts discounted = ChargeAmounts.of(base, hnl("10.00"), tax.amount());
        ChargeAmounts otherTax = ChargeAmounts.of(base, hnl("0.00"), hnl("1.00"));

        assertThatThrownBy(() -> new ManualChargeRequest(UUID.randomUUID(), STUDENT, CONCEPT, "FINE", period, discounted, tax,
                REASON, REQUESTER, REQUESTED, "key-1", HASH)).isInstanceOf(InvalidChargesValueException.class);
        assertThatThrownBy(() -> new ManualChargeRequest(UUID.randomUUID(), STUDENT, CONCEPT, "FINE", period, otherTax, tax,
                REASON, REQUESTER, REQUESTED, "key-1", HASH)).isInstanceOf(InvalidChargesValueException.class);
    }

    // --- The status is derived ---

    @Test
    void aRequestIsPendingForSeventyTwoHoursSharpAndExpiredFromThenOn() {
        ManualChargeRequest request = pending();

        assertThat(request.statusAt(null, REQUESTED)).isEqualTo(ManualChargeStatus.PENDING);
        assertThat(request.statusAt(null, REQUESTED.plus(Duration.ofHours(72)))).isEqualTo(ManualChargeStatus.PENDING);
        assertThat(request.statusAt(null, REQUESTED.plus(Duration.ofHours(72)).plusMillis(1)))
                .isEqualTo(ManualChargeStatus.EXPIRED);
        assertThat(request.statusAt(null, REQUESTED.plus(Duration.ofHours(72)).plusSeconds(60)))
                .isEqualTo(ManualChargeStatus.EXPIRED);
        assertThat(request.expiresAt()).isEqualTo(REQUESTED.plus(Duration.ofHours(72)));
    }

    @Test
    void aDecisionDecidesTheStatusAndAnExpiredRequestThatWasDecidedInTimeStaysDecided() {
        ManualChargeRequest request = pending();
        ManualChargeDecision approval = request.approve(Optional.empty(), UUID.randomUUID(), APPROVER,
                REQUESTED.plus(Duration.ofHours(1)), UUID.randomUUID(), "key-2", HASH);
        ManualChargeDecision rejection = request.reject(Optional.empty(), UUID.randomUUID(), APPROVER,
                ManualChargeReason.of("No corresponde cobrar este carne"), REQUESTED.plus(Duration.ofHours(1)), "key-3",
                HASH);
        Instant muchLater = REQUESTED.plus(Duration.ofDays(30));

        assertThat(request.statusAt(approval, muchLater)).isEqualTo(ManualChargeStatus.APPROVED);
        assertThat(request.statusAt(rejection, muchLater)).isEqualTo(ManualChargeStatus.REJECTED);
    }

    // --- The decision ---

    @Test
    void anotherPersonApprovesAndTheDecisionNamesTheChargeAndCarriesNoReason() {
        ManualChargeRequest request = pending();
        UUID decisionId = UUID.randomUUID();
        UUID charge = UUID.randomUUID();
        Instant now = REQUESTED.plus(Duration.ofHours(5));

        ManualChargeDecision decision = request.approve(Optional.empty(), decisionId, APPROVER, now, charge, "key-2", HASH);

        assertThat(decision.kind()).isEqualTo(ManualChargeDecisionKind.APPROVED);
        assertThat(decision.id()).isEqualTo(decisionId);
        assertThat(decision.requestId()).isEqualTo(request.id());
        assertThat(decision.chargeId()).isEqualTo(charge);
        assertThat(decision.reason()).isNull();
        assertThat(decision.decidedBy()).isEqualTo(APPROVER);
        assertThat(decision.decidedAt()).isEqualTo(now);
        assertThat(decision.answers(HASH)).isTrue();
        assertThat(decision.answers("b".repeat(64))).isFalse();
    }

    @Test
    void aRejectionCarriesItsReasonAndNoCharge() {
        ManualChargeRequest request = pending();
        ManualChargeReason because = ManualChargeReason.of("El carne ya fue repuesto en secretaria");

        ManualChargeDecision decision = request.reject(Optional.empty(), UUID.randomUUID(), APPROVER, because, REQUESTED,
                "key-2", HASH);

        assertThat(decision.kind()).isEqualTo(ManualChargeDecisionKind.REJECTED);
        assertThat(decision.reason().text()).isEqualTo("El carne ya fue repuesto en secretaria");
        assertThat(decision.chargeId()).isNull();
        assertThat(decision.toString()).doesNotContain("carne");
    }

    @Test
    void theOneWhoRequestedNeitherApprovesNorRejects() {
        ManualChargeRequest request = pending();

        assertThatThrownBy(() -> request.approve(Optional.empty(), UUID.randomUUID(), REQUESTER, REQUESTED,
                UUID.randomUUID(), "key-2", HASH)).isInstanceOf(SelfApprovalForbiddenException.class)
                .extracting("code").isEqualTo("self-approval-forbidden");
        assertThatThrownBy(() -> request.reject(Optional.empty(), UUID.randomUUID(), REQUESTER,
                ManualChargeReason.of("No corresponde cobrar este carne"), REQUESTED, "key-2", HASH))
                .isInstanceOf(SelfApprovalForbiddenException.class);
    }

    @Test
    void aRequestThatWasDecidedIsNotDecidedAgainByAnyoneInEitherDirection() {
        ManualChargeRequest request = pending();
        ManualChargeDecision approval = request.approve(Optional.empty(), UUID.randomUUID(), APPROVER, REQUESTED,
                UUID.randomUUID(), "key-2", HASH);
        UUID another = UUID.randomUUID();

        assertThatThrownBy(() -> request.approve(Optional.of(approval), UUID.randomUUID(), another, REQUESTED,
                UUID.randomUUID(), "key-3", HASH)).isInstanceOf(ManualChargeAlreadyDecidedException.class)
                .extracting("code").isEqualTo("manual-charge-already-decided");
        assertThatThrownBy(() -> request.reject(Optional.of(approval), UUID.randomUUID(), another,
                ManualChargeReason.of("No corresponde cobrar este carne"), REQUESTED, "key-3", HASH))
                .isInstanceOf(ManualChargeAlreadyDecidedException.class);
    }

    @Test
    void aRequestOfMoreThanSeventyTwoHoursCannotBeApprovedNorRejectedButExactlySeventyTwoCan() {
        ManualChargeRequest request = pending();
        Instant limit = REQUESTED.plus(Duration.ofHours(72));
        Instant late = limit.plus(Duration.ofMinutes(1));

        assertThat(request.approve(Optional.empty(), UUID.randomUUID(), APPROVER, limit, UUID.randomUUID(), "key-2", HASH))
                .isNotNull();
        assertThatThrownBy(() -> request.approve(Optional.empty(), UUID.randomUUID(), APPROVER, late, UUID.randomUUID(),
                "key-2", HASH)).isInstanceOf(ApprovalExpiredException.class).extracting("code")
                .isEqualTo("approval-expired");
        assertThatThrownBy(() -> request.reject(Optional.empty(), UUID.randomUUID(), APPROVER,
                ManualChargeReason.of("No corresponde cobrar este carne"), late, "key-2", HASH))
                .isInstanceOf(ApprovalExpiredException.class);
    }

    @Test
    void theSecondPersonRuleComesBeforeTheOthersSoTheRequesterLearnsNothingOfTheStateOfHisOwnRequest() {
        ManualChargeRequest request = pending();
        ManualChargeDecision approval = request.approve(Optional.empty(), UUID.randomUUID(), APPROVER, REQUESTED,
                UUID.randomUUID(), "key-2", HASH);
        Instant late = REQUESTED.plus(Duration.ofDays(10));

        assertThatThrownBy(() -> request.approve(Optional.of(approval), UUID.randomUUID(), REQUESTER, late,
                UUID.randomUUID(), "key-3", HASH)).isInstanceOf(SelfApprovalForbiddenException.class);
    }

    // --- The terms of the approval ---

    @Test
    void theApprovalFindsTheSameTaxAndCategoryOrItIsAConflict() {
        Money base = hnl("500.00");
        ManualChargeRequest request = open(base, taxOf("15", base));

        request.requireTermsOf(taxOf("15", base), "FINE");

        assertThatThrownBy(() -> request.requireTermsOf(taxOf("18", base), "FINE"))
                .isInstanceOf(ManualChargeTermsChangedException.class).extracting("code")
                .isEqualTo("manual-charge-terms-changed");
        assertThatThrownBy(() -> request.requireTermsOf(ChargeTax.none(CurrencyCode.HNL), "FINE"))
                .isInstanceOf(ManualChargeTermsChangedException.class);
        assertThatThrownBy(() -> request.requireTermsOf(taxOf("15", base), "MATERIAL"))
                .isInstanceOf(ManualChargeTermsChangedException.class);
    }

    @Test
    void aTaxFromAnotherValidityOfTheSamePercentageIsAChangeOfTerms() {
        Money base = hnl("500.00");
        ManualChargeRequest request = open(base, taxOf("15", base));
        TaxRateInfo renewed = new TaxRateInfo(RATE, true, List.of(new TaxRateInfo.Validity(UUID.randomUUID(),
                Percentage.of("15"), LocalDate.parse("2027-01-01"), null)));

        assertThatThrownBy(() -> request.requireTermsOf(ChargeTax.taxable(renewed, FEBRUARY, base), "FINE"))
                .isInstanceOf(ManualChargeTermsChangedException.class);
    }

    // --- The decision as a value ---

    @Test
    void anApprovalWithoutItsChargeOrARejectionWithoutItsReasonIsNotADecision() {
        UUID id = UUID.randomUUID();
        UUID request = UUID.randomUUID();

        assertThatThrownBy(() -> new ManualChargeDecision(id, request, ManualChargeDecisionKind.APPROVED, null, null,
                APPROVER, REQUESTED, "key", HASH)).isInstanceOf(InvalidChargesValueException.class);
        assertThatThrownBy(() -> new ManualChargeDecision(id, request, ManualChargeDecisionKind.REJECTED, null, null,
                APPROVER, REQUESTED, "key", HASH)).isInstanceOf(InvalidChargesValueException.class);
        assertThatThrownBy(() -> new ManualChargeDecision(id, request, ManualChargeDecisionKind.APPROVED, REASON,
                UUID.randomUUID(), APPROVER, REQUESTED, "key", HASH)).isInstanceOf(InvalidChargesValueException.class);
        assertThatThrownBy(() -> new ManualChargeDecision(id, request, ManualChargeDecisionKind.REJECTED, REASON,
                UUID.randomUUID(), APPROVER, REQUESTED, "key", HASH)).isInstanceOf(InvalidChargesValueException.class);
    }

    @Test
    void theRequestAnswersTheSameHashOnlyAndNeverPrintsItsReasonOrItsAmounts() {
        ManualChargeRequest request = pending();

        assertThat(request.answers(HASH)).isTrue();
        assertThat(request.answers("c".repeat(64))).isFalse();
        // Exact text, not a substring check: the random ids may contain "500" by chance.
        assertThat(request.toString())
                .isEqualTo("ManualChargeRequest[id=" + request.id() + ", studentId=" + STUDENT + "]")
                .doesNotContain("carne");
    }
}
