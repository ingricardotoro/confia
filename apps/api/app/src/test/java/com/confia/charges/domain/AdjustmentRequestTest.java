package com.confia.charges.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.kernel.CurrencyCode;
import com.confia.kernel.Money;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The rules of the request for an adjustment in favor of the student (docs/cortes/charges-adjustments.md): what it takes to open one,
 * the balance it may reach, the 72 hours, the second person and the approval that finds the balance again. Every amount is fictional.
 */
class AdjustmentRequestTest {

    private static final UUID CHARGE = UUID.randomUUID();
    private static final UUID STUDENT = UUID.randomUUID();
    private static final UUID REQUESTER = UUID.randomUUID();
    private static final UUID APPROVER = UUID.randomUUID();
    private static final Instant REQUESTED = Instant.parse("2027-02-10T18:00:00Z");
    private static final ManualChargeReason REASON = ManualChargeReason.of("Cobro de mas por error de captura");
    private static final String HASH = "a".repeat(64);

    private static Money hnl(String amount) {
        return Money.of(amount, CurrencyCode.HNL);
    }

    private static AdjustableCharge charge(String total, boolean voided) {
        return new AdjustableCharge(CHARGE, STUDENT, hnl(total), voided);
    }

    private static ChargeBalance owing(String total) {
        return ChargeBalance.of(hnl(total), Money.zero(CurrencyCode.HNL), false);
    }

    private static AdjustmentRequest open(Money amount) {
        return AdjustmentRequest.open(UUID.randomUUID(), charge("1500.00", false), owing("1500.00"), amount, REASON,
                REQUESTER, REQUESTED, "key-1", HASH);
    }

    private static AdjustmentRequest pending() {
        return open(hnl("100.00"));
    }

    // --- Opening a request ---

    @Test
    void aRequestKeepsTheChargeTheStudentTheAmountAndTheReasonAndIsPending() {
        AdjustmentRequest request = open(hnl("100.00"));

        assertThat(request.chargeId()).isEqualTo(CHARGE);
        assertThat(request.studentId()).isEqualTo(STUDENT);
        assertThat(request.amount()).isEqualTo(hnl("100.00"));
        assertThat(request.currency()).isEqualTo(CurrencyCode.HNL);
        assertThat(request.reason()).isEqualTo(REASON);
        assertThat(request.requestedBy()).isEqualTo(REQUESTER);
        assertThat(request.statusAt(null, REQUESTED)).isEqualTo(ManualChargeStatus.PENDING);
    }

    @Test
    void theWholeOutstandingBalanceAndTheSmallestUnitAreAccepted() {
        assertThat(open(hnl("1500.00")).amount()).isEqualTo(hnl("1500.00"));
        assertThat(open(hnl("0.01")).amount()).isEqualTo(hnl("0.01"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0.00", "-1.00", "-0.01", "10.001", "0.005"})
    void anAmountThatIsZeroNegativeOrBeyondTheMinorUnitIsRefused(String amount) {
        assertThatThrownBy(() -> open(hnl(amount))).isInstanceOf(InvalidChargesValueException.class);
    }

    @Test
    void anAmountInAnotherCurrencyThanTheChargeIsRefused() {
        assertThatThrownBy(() -> open(Money.of("10.00", CurrencyCode.USD))).isInstanceOf(InvalidChargesValueException.class);
    }

    @Test
    void anAmountAboveWhatIsOutstandingIsRefusedByASingleCent() {
        assertThatThrownBy(() -> open(hnl("1500.01"))).isInstanceOf(AdjustmentExceedsBalanceException.class);
    }

    @Test
    void whatPaymentsAndApprovedAdjustmentsAlreadyCoveredIsNotAdjustedAgain() {
        ChargeBalance balance = ChargeBalance.of(hnl("1500.00"), hnl("1000.00"), hnl("400.00"), false);

        assertThat(AdjustmentRequest.open(UUID.randomUUID(), charge("1500.00", false), balance, hnl("100.00"), REASON,
                REQUESTER, REQUESTED, "k", HASH).amount()).isEqualTo(hnl("100.00"));
        assertThatThrownBy(() -> AdjustmentRequest.open(UUID.randomUUID(), charge("1500.00", false), balance, hnl("100.01"),
                REASON, REQUESTER, REQUESTED, "k", HASH)).isInstanceOf(AdjustmentExceedsBalanceException.class);
    }

    @Test
    void aChargeThatIsPaidInFullHasNothingToAdjust() {
        ChargeBalance paid = ChargeBalance.of(hnl("1500.00"), hnl("1500.00"), false);

        assertThatThrownBy(() -> AdjustmentRequest.open(UUID.randomUUID(), charge("1500.00", false), paid, hnl("0.01"),
                REASON, REQUESTER, REQUESTED, "k", HASH)).isInstanceOf(AdjustmentExceedsBalanceException.class);
    }

    @Test
    void aVoidedChargeIsNotAdjustable() {
        AdjustableCharge voided = charge("1500.00", true);
        ChargeBalance none = ChargeBalance.of(hnl("1500.00"), Money.zero(CurrencyCode.HNL), true);

        assertThatThrownBy(() -> AdjustmentRequest.open(UUID.randomUUID(), voided, none, hnl("10.00"), REASON, REQUESTER,
                REQUESTED, "k", HASH)).isInstanceOf(ChargeNotAdjustableException.class);
    }

    // --- Status and the 72 hours ---

    @Test
    void theRequestIsPendingFor72HoursAndExpiredAfterThatAndTheDecisionDecidesTheStatus() {
        AdjustmentRequest request = pending();
        Instant limit = REQUESTED.plus(Duration.ofHours(72));

        assertThat(request.expiresAt()).isEqualTo(limit);
        assertThat(request.statusAt(null, limit)).isEqualTo(ManualChargeStatus.PENDING);
        assertThat(request.statusAt(null, limit.plusNanos(1))).isEqualTo(ManualChargeStatus.EXPIRED);
        AdjustmentDecision approved = request.approve(Optional.empty(), UUID.randomUUID(), APPROVER, REQUESTED.plusSeconds(60),
                UUID.randomUUID(), "k-2", HASH);
        assertThat(request.statusAt(approved, limit.plus(Duration.ofDays(30)))).isEqualTo(ManualChargeStatus.APPROVED);
    }

    // --- Decisions ---

    @Test
    void anotherPersonApprovesAndTheDecisionNamesTheLedgerTransaction() {
        AdjustmentRequest request = pending();
        UUID posted = UUID.randomUUID();

        AdjustmentDecision decision = request.approve(Optional.empty(), UUID.randomUUID(), APPROVER, REQUESTED.plusSeconds(60),
                posted, "k-2", HASH);

        assertThat(decision.kind()).isEqualTo(ManualChargeDecisionKind.APPROVED);
        assertThat(decision.ledgerTransactionId()).isEqualTo(posted);
        assertThat(decision.reason()).isNull();
        assertThat(decision.decidedBy()).isEqualTo(APPROVER);
        assertThat(decision.requestId()).isEqualTo(request.id());
    }

    @Test
    void aRejectionCarriesItsReasonAndNoLedgerTransaction() {
        AdjustmentRequest request = pending();
        ManualChargeReason why = ManualChargeReason.of("El cobro era correcto segun el contrato");

        AdjustmentDecision decision = request.reject(Optional.empty(), UUID.randomUUID(), APPROVER, why,
                REQUESTED.plusSeconds(60), "k-2", HASH);

        assertThat(decision.kind()).isEqualTo(ManualChargeDecisionKind.REJECTED);
        assertThat(decision.reason()).isEqualTo(why);
        assertThat(decision.ledgerTransactionId()).isNull();
        assertThat(request.statusAt(decision, REQUESTED)).isEqualTo(ManualChargeStatus.REJECTED);
    }

    @Test
    void theRequesterNeitherApprovesNorRejectsItsOwnRequest() {
        AdjustmentRequest request = pending();
        Instant now = REQUESTED.plusSeconds(60);

        assertThatThrownBy(() -> request.approve(Optional.empty(), UUID.randomUUID(), REQUESTER, now, UUID.randomUUID(), "k",
                HASH)).isInstanceOf(SelfApprovalForbiddenException.class);
        assertThatThrownBy(() -> request.reject(Optional.empty(), UUID.randomUUID(), REQUESTER, REASON, now, "k", HASH))
                .isInstanceOf(SelfApprovalForbiddenException.class);
        assertThatThrownBy(() -> request.requireNotRequester(REQUESTER)).isInstanceOf(SelfApprovalForbiddenException.class);
        request.requireNotRequester(APPROVER);
    }

    @Test
    void aSecondDecisionIsRefusedAndTheSelfApprovalIsToldBeforeAnythingElse() {
        AdjustmentRequest request = pending();
        Instant now = REQUESTED.plusSeconds(60);
        AdjustmentDecision first = request.approve(Optional.empty(), UUID.randomUUID(), APPROVER, now, UUID.randomUUID(), "k",
                HASH);

        assertThatThrownBy(() -> request.reject(Optional.of(first), UUID.randomUUID(), UUID.randomUUID(), REASON, now, "k2",
                HASH)).isInstanceOf(AdjustmentAlreadyDecidedException.class);
        assertThatThrownBy(() -> request.requireDecidable(Optional.of(first), REQUESTER, now.plus(Duration.ofDays(9))))
                .isInstanceOf(SelfApprovalForbiddenException.class);
    }

    @Test
    void aDecisionAfter72HoursIsRefusedAndExactly72HoursIsStillInTime() {
        AdjustmentRequest request = pending();
        Instant limit = REQUESTED.plus(Duration.ofHours(72));

        request.requireDecidable(Optional.empty(), APPROVER, limit);
        assertThatThrownBy(() -> request.requireDecidable(Optional.empty(), APPROVER, limit.plusNanos(1)))
                .isInstanceOf(ApprovalExpiredException.class);
    }

    // --- The approval finds the balance again ---

    @Test
    void theApprovalChecksTheBalanceOfTheChargeAgainAndRefusesWhatNowExceedsIt() {
        AdjustmentRequest request = open(hnl("600.00"));
        ChargeBalance afterAPayment = ChargeBalance.of(hnl("1500.00"), hnl("1000.00"), false);

        request.requireCoveredBy(charge("1500.00", false), owing("1500.00"));
        assertThatThrownBy(() -> request.requireCoveredBy(charge("1500.00", false), afterAPayment))
                .isInstanceOf(AdjustmentExceedsBalanceException.class);
        assertThatThrownBy(() -> request.requireCoveredBy(charge("1500.00", true),
                ChargeBalance.of(hnl("1500.00"), Money.zero(CurrencyCode.HNL), true)))
                .isInstanceOf(ChargeNotAdjustableException.class);
    }

    @Test
    void theReasonNeverReachesAStringRepresentation() {
        assertThat(pending().toString()).doesNotContain("Cobro de mas");
    }
}
