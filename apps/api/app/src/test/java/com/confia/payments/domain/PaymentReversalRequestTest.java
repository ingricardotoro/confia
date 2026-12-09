package com.confia.payments.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The request and the decision of the reversal of a payment (docs/cortes/payments-reversal.md), without a database. */
class PaymentReversalRequestTest {

    private static final Instant NOW = Instant.parse("2027-02-10T18:00:00Z");
    private static final LocalDate TODAY = LocalDate.parse("2027-02-10");
    private static final String HASH = "a".repeat(64);
    private static final String TEXT = "Cobro duplicado del mismo recibo";

    private final UUID requester = UUID.randomUUID();
    private final UUID approver = UUID.randomUUID();
    private final UUID student = UUID.randomUUID();

    private Payment cash() {
        PaymentRequest request = PaymentRequest.of(student, null, "CASH", "1500.00", TODAY, TODAY, null, null, null);
        return Payment.cash(UUID.randomUUID(), request, UUID.randomUUID(), NOW, "key", HASH, UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID());
    }

    private Payment declared() {
        PaymentRequest request = PaymentRequest.of(student, null, "BANK_TRANSFER", "100.00", TODAY, TODAY, "BAC-123456",
                "BAC", null);
        return Payment.declaredTransfer(UUID.randomUUID(), request, UUID.randomUUID(), NOW, "key", HASH);
    }

    private PaymentReversalRequest open(Payment payment) {
        return PaymentReversalRequest.open(UUID.randomUUID(), payment, ReversalReason.of(TEXT), requester, NOW, "k", HASH);
    }

    @Test
    void aConfirmedPaymentIsRequestedInFullForItsOwnAmountAndStudent() {
        Payment payment = cash();

        PaymentReversalRequest request = open(payment);

        assertThat(request.paymentId()).isEqualTo(payment.id());
        assertThat(request.studentId()).isEqualTo(student);
        assertThat(request.amount()).isEqualTo(payment.amount());
        assertThat(request.statusAt(null, NOW)).isEqualTo(ReversalStatus.PENDING);
    }

    @Test
    void aPaymentThatIsNotConfirmedIsNotReversibleAndAReversedOneNeitherTwice() {
        assertThatThrownBy(() -> open(declared())).isInstanceOf(PaymentNotReversibleException.class);
        Payment reversed = cash().reversed();
        assertThat(reversed.status()).isEqualTo(PaymentStatus.REVERSED);
        assertThatThrownBy(() -> open(reversed)).isInstanceOf(PaymentNotReversibleException.class);
        assertThatThrownBy(reversed::reversed).isInstanceOf(PaymentNotReversibleException.class);
    }

    @Test
    void theReasonIsFromTwentyToFiveHundredCharacters() {
        assertThatThrownBy(() -> ReversalReason.of("x".repeat(19))).isInstanceOf(InvalidPaymentsValueException.class);
        assertThatThrownBy(() -> ReversalReason.of("x".repeat(501))).isInstanceOf(InvalidPaymentsValueException.class);
        assertThatThrownBy(() -> ReversalReason.of(null)).isInstanceOf(InvalidPaymentsValueException.class);
        assertThat(ReversalReason.of("x".repeat(20)).length()).isEqualTo(20);
        assertThat(ReversalReason.of("y".repeat(500)).length()).isEqualTo(500);
        assertThat(ReversalReason.of(TEXT).toString()).doesNotContain("duplicado");
    }

    @Test
    void theStatusIsDerivedFromTheDecisionAndTheClockAndExactly72HoursIsStillInTime() {
        Payment payment = cash();
        PaymentReversalRequest request = open(payment);
        Instant limit = NOW.plus(Duration.ofHours(72));

        assertThat(request.statusAt(null, limit)).isEqualTo(ReversalStatus.PENDING);
        assertThat(request.statusAt(null, limit.plusMillis(1))).isEqualTo(ReversalStatus.EXPIRED);
        PaymentReversalDecision approved = request.approve(Optional.empty(), payment, UUID.randomUUID(), approver, NOW,
                UUID.randomUUID(), UUID.randomUUID(), "k2", HASH);
        assertThat(request.statusAt(approved, limit.plusSeconds(5))).as("a decision wins over the clock")
                .isEqualTo(ReversalStatus.APPROVED);
        PaymentReversalDecision rejected = request.reject(Optional.empty(), UUID.randomUUID(), approver,
                ReversalReason.of(TEXT), NOW, "k3", HASH);
        assertThat(request.statusAt(rejected, NOW)).isEqualTo(ReversalStatus.REJECTED);
    }

    @Test
    void whoRequestedItNeitherApprovesNorRejectsIt() {
        Payment payment = cash();
        PaymentReversalRequest request = open(payment);

        assertThatThrownBy(() -> request.approve(Optional.empty(), payment, UUID.randomUUID(), requester, NOW,
                UUID.randomUUID(), null, "k", HASH)).isInstanceOf(SelfApprovalForbiddenException.class);
        assertThatThrownBy(() -> request.reject(Optional.empty(), UUID.randomUUID(), requester, ReversalReason.of(TEXT),
                NOW, "k", HASH)).isInstanceOf(SelfApprovalForbiddenException.class);
    }

    @Test
    void aDecidedRequestIsNotDecidedAgainAndAnExpiredOneIsNotDecidedAtAll() {
        Payment payment = cash();
        PaymentReversalRequest request = open(payment);
        PaymentReversalDecision rejected = request.reject(Optional.empty(), UUID.randomUUID(), approver,
                ReversalReason.of(TEXT), NOW, "k3", HASH);

        assertThatThrownBy(() -> request.approve(Optional.of(rejected), payment, UUID.randomUUID(), approver, NOW,
                UUID.randomUUID(), UUID.randomUUID(), "k", HASH)).isInstanceOf(PaymentReversalAlreadyDecidedException.class);
        Instant late = NOW.plus(Duration.ofHours(72)).plusSeconds(1);
        assertThatThrownBy(() -> request.approve(Optional.empty(), payment, UUID.randomUUID(), approver, late,
                UUID.randomUUID(), UUID.randomUUID(), "k", HASH)).isInstanceOf(ApprovalExpiredException.class);
        assertThatThrownBy(() -> request.reject(Optional.empty(), UUID.randomUUID(), approver, ReversalReason.of(TEXT),
                late, "k", HASH)).isInstanceOf(ApprovalExpiredException.class);
    }

    @Test
    void anApprovalOfAPaymentThatIsNoLongerConfirmedIsRefused() {
        Payment payment = cash();
        PaymentReversalRequest request = open(payment);

        assertThatThrownBy(() -> request.approve(Optional.empty(), payment.reversed(), UUID.randomUUID(), approver, NOW,
                UUID.randomUUID(), UUID.randomUUID(), "k", HASH)).isInstanceOf(PaymentNotReversibleException.class);
    }

    @Test
    void theShapeOfADecisionIsAnApprovalWithItsPostingOrARejectionWithItsReason() {
        UUID id = UUID.randomUUID();
        UUID request = UUID.randomUUID();
        UUID posting = UUID.randomUUID();
        assertThatThrownBy(() -> new PaymentReversalDecision(id, request, ReversalDecisionKind.APPROVED, null, null, null,
                approver, NOW, "k", HASH)).isInstanceOf(InvalidPaymentsValueException.class);
        assertThatThrownBy(() -> new PaymentReversalDecision(id, request, ReversalDecisionKind.APPROVED,
                ReversalReason.of(TEXT), posting, null, approver, NOW, "k", HASH))
                .isInstanceOf(InvalidPaymentsValueException.class);
        assertThatThrownBy(() -> new PaymentReversalDecision(id, request, ReversalDecisionKind.REJECTED, null, null, null,
                approver, NOW, "k", HASH)).isInstanceOf(InvalidPaymentsValueException.class);
        assertThatThrownBy(() -> new PaymentReversalDecision(id, request, ReversalDecisionKind.REJECTED,
                ReversalReason.of(TEXT), null, UUID.randomUUID(), approver, NOW, "k", HASH))
                .isInstanceOf(InvalidPaymentsValueException.class);
        assertThat(new PaymentReversalDecision(id, request, ReversalDecisionKind.APPROVED, null, posting, null, approver,
                NOW, "k", HASH).answers(HASH)).isTrue();
        assertThat(new PaymentReversalDecision(id, request, ReversalDecisionKind.APPROVED, null, posting, null, approver,
                NOW, "k", HASH).toString()).doesNotContain(HASH);
    }
}
