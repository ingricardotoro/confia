package com.confia.payments.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.kernel.CurrencyCode;
import com.confia.kernel.Money;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The request, the decision, the cancellation and the delivery of a refund of credit (docs/cortes/payments-credit-refund.md), without a database. */
class CreditRefundRequestTest {

    private static final Instant NOW = Instant.parse("2027-02-10T18:00:00Z");
    private static final String HASH = "a".repeat(64);
    private static final String TEXT = "El encargado pidio la devolucion del saldo";

    private final UUID requester = UUID.randomUUID();
    private final UUID approver = UUID.randomUUID();
    private final UUID cashier = UUID.randomUUID();
    private final UUID student = UUID.randomUUID();
    private final UUID guardian = UUID.randomUUID();

    private static Money hnl(String amount) {
        return Money.of(amount, CurrencyCode.HNL);
    }

    private CreditRefundRequest open(PaymentMethod method, String amount) {
        return CreditRefundRequest.open(UUID.randomUUID(), student, guardian, method, hnl(amount), RefundReason.of(TEXT),
                requester, NOW, "k", HASH);
    }

    private CreditRefundDecision approval(CreditRefundRequest request, Instant at) {
        return request.approve(Optional.empty(), UUID.randomUUID(), approver, at, "d-1", HASH);
    }

    private CreditRefundCancellation cancellationOf(CreditRefundRequest request, CreditRefundDecision decision) {
        return request.cancel(Optional.of(decision), Optional.empty(), Optional.empty(), UUID.randomUUID(), approver,
                RefundReason.of(TEXT), NOW.plusSeconds(60), "c-1", HASH);
    }

    private CreditRefundDelivery cashDeliveryOf(CreditRefundRequest request, CreditRefundDecision decision) {
        return request.deliverCash(Optional.of(decision), Optional.empty(), Optional.empty(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), cashier, NOW.plusSeconds(120), "x-1", HASH);
    }

    @Test
    void aRequestKeepsItsStudentGuardianMethodAndAmountAndIsPendingUntilItExpires() {
        CreditRefundRequest request = open(PaymentMethod.CASH, "300.00");

        assertThat(request.studentId()).isEqualTo(student);
        assertThat(request.guardianId()).isEqualTo(guardian);
        assertThat(request.method()).isEqualTo(PaymentMethod.CASH);
        assertThat(request.amount()).isEqualTo(hnl("300.00"));
        assertThat(request.statusAt(null, null, null, NOW)).isEqualTo(RefundStatus.PENDING);
        assertThat(request.expiresAt()).isEqualTo(NOW.plus(Duration.ofHours(72)));
        assertThat(request).hasToString("CreditRefundRequest[id=" + request.id() + ", studentId=" + student + ", method=CASH]");
    }

    @Test
    void theAmountIsPositiveInHnlAndInTheMinorUnit() {
        assertThatThrownBy(() -> open(PaymentMethod.CASH, "0.00")).isInstanceOf(InvalidPaymentsValueException.class);
        assertThatThrownBy(() -> open(PaymentMethod.CASH, "-1.00")).isInstanceOf(InvalidPaymentsValueException.class);
        assertThatThrownBy(() -> open(PaymentMethod.CASH, "1.005")).isInstanceOf(InvalidPaymentsValueException.class);
        assertThatThrownBy(() -> CreditRefundRequest.open(UUID.randomUUID(), student, guardian, PaymentMethod.CASH,
                Money.of("1.00", CurrencyCode.USD), RefundReason.of(TEXT), requester, NOW, "k", HASH))
                .isInstanceOf(InvalidPaymentsValueException.class);
        assertThat(open(PaymentMethod.BANK_TRANSFER, "0.01").amount()).isEqualTo(hnl("0.01"));
    }

    @Test
    void theReasonHasBetween20And500CharactersWithoutControlCharacters() {
        assertThatThrownBy(() -> RefundReason.of("corto")).isInstanceOf(InvalidPaymentsValueException.class);
        assertThatThrownBy(() -> RefundReason.of("x".repeat(501))).isInstanceOf(InvalidPaymentsValueException.class);
        assertThatThrownBy(() -> RefundReason.of(null)).isInstanceOf(InvalidPaymentsValueException.class);
        assertThatThrownBy(() -> RefundReason.of("x".repeat(19) + "\n")).isInstanceOf(InvalidPaymentsValueException.class);
        assertThat(RefundReason.of("x".repeat(20)).length()).isEqualTo(20);
        assertThat(RefundReason.of("x".repeat(500)).length()).isEqualTo(500);
        assertThat(RefundReason.of(TEXT)).hasToString("RefundReason[length=" + TEXT.length() + "]");
    }

    @Test
    void exactly72HoursIsStillInTimeAndOneInstantMoreIsExpired() {
        CreditRefundRequest request = open(PaymentMethod.CASH, "10.00");
        Instant limit = NOW.plus(Duration.ofHours(72));

        assertThat(request.expiredAt(limit)).isFalse();
        assertThat(request.expiredAt(limit.plusNanos(1))).isTrue();
        assertThat(request.statusAt(null, null, null, limit)).isEqualTo(RefundStatus.PENDING);
        assertThat(request.statusAt(null, null, null, limit.plusNanos(1))).isEqualTo(RefundStatus.EXPIRED);
        assertThat(approval(request, limit).kind()).isEqualTo(RefundDecisionKind.APPROVED);
        assertThatThrownBy(() -> approval(request, limit.plusNanos(1))).isInstanceOf(ApprovalExpiredException.class);
    }

    @Test
    void whoRequestedNeverDecidesNorRejects() {
        CreditRefundRequest request = open(PaymentMethod.CASH, "10.00");

        assertThatThrownBy(() -> request.approve(Optional.empty(), UUID.randomUUID(), requester, NOW, "d", HASH))
                .isInstanceOf(SelfApprovalForbiddenException.class);
        assertThatThrownBy(() -> request.reject(Optional.empty(), UUID.randomUUID(), requester, RefundReason.of(TEXT), NOW, "d",
                HASH)).isInstanceOf(SelfApprovalForbiddenException.class);
    }

    @Test
    void aRequestIsDecidedOnceAndTheStatusFollowsTheLastRecord() {
        CreditRefundRequest request = open(PaymentMethod.CASH, "10.00");
        CreditRefundDecision approved = approval(request, NOW.plusSeconds(5));

        assertThat(request.statusAt(approved, null, null, NOW.plusSeconds(10))).isEqualTo(RefundStatus.APPROVED);
        // an approved refund stays approved however long it waits for its delivery
        assertThat(request.statusAt(approved, null, null, NOW.plus(Duration.ofDays(30)))).isEqualTo(RefundStatus.APPROVED);
        assertThatThrownBy(() -> request.approve(Optional.of(approved), UUID.randomUUID(), approver, NOW, "d-2", HASH))
                .isInstanceOf(CreditRefundAlreadyDecidedException.class);
        CreditRefundDecision rejected = request.reject(Optional.empty(), UUID.randomUUID(), approver, RefundReason.of(TEXT),
                NOW.plusSeconds(5), "d-3", HASH);
        assertThat(request.statusAt(rejected, null, null, NOW)).isEqualTo(RefundStatus.REJECTED);
        assertThat(rejected.reason().text()).isEqualTo(TEXT);
        CreditRefundCancellation cancelled = cancellationOf(request, approved);
        assertThat(request.statusAt(approved, cancelled, null, NOW)).isEqualTo(RefundStatus.CANCELLED);
        CreditRefundDelivery delivered = cashDeliveryOf(request, approved);
        assertThat(request.statusAt(approved, null, delivered, NOW)).isEqualTo(RefundStatus.DELIVERED);
    }

    @Test
    void aDecisionKeepsItsShape() {
        CreditRefundRequest request = open(PaymentMethod.CASH, "10.00");

        assertThatThrownBy(() -> new CreditRefundDecision(UUID.randomUUID(), request.id(), RefundDecisionKind.REJECTED, null,
                approver, NOW, "d", HASH)).isInstanceOf(InvalidPaymentsValueException.class);
        assertThatThrownBy(() -> new CreditRefundDecision(UUID.randomUUID(), request.id(), RefundDecisionKind.APPROVED,
                RefundReason.of(TEXT), approver, NOW, "d", HASH)).isInstanceOf(InvalidPaymentsValueException.class);
        assertThat(approval(request, NOW).answers(HASH)).isTrue();
        assertThat(approval(request, NOW).answers("b".repeat(64))).isFalse();
        assertThat(approval(request, NOW).toString()).doesNotContain(TEXT);
    }

    @Test
    void anApprovedRefundIsCancelledOnceAndNeverAfterItsDelivery() {
        CreditRefundRequest request = open(PaymentMethod.CASH, "10.00");
        CreditRefundDecision approved = approval(request, NOW.plusSeconds(5));
        CreditRefundCancellation cancelled = cancellationOf(request, approved);

        assertThat(cancelled.requestId()).isEqualTo(request.id());
        assertThat(cancelled.reason().text()).isEqualTo(TEXT);
        assertThat(cancelled.toString()).doesNotContain(TEXT);
        assertThatThrownBy(() -> request.cancel(Optional.of(approved), Optional.of(cancelled), Optional.empty(), UUID.randomUUID(),
                approver, RefundReason.of(TEXT), NOW, "c-2", HASH)).isInstanceOf(CreditRefundAlreadyDecidedException.class);
        CreditRefundDelivery delivered = cashDeliveryOf(request, approved);
        assertThatThrownBy(() -> request.cancel(Optional.of(approved), Optional.empty(), Optional.of(delivered),
                UUID.randomUUID(), approver, RefundReason.of(TEXT), NOW, "c-3", HASH))
                .isInstanceOf(CreditRefundAlreadyDecidedException.class);
    }

    @Test
    void aRefundThatNobodyApprovedIsNeitherCancelledNorDelivered() {
        CreditRefundRequest request = open(PaymentMethod.CASH, "10.00");

        assertThatThrownBy(() -> request.cancel(Optional.empty(), Optional.empty(), Optional.empty(), UUID.randomUUID(), approver,
                RefundReason.of(TEXT), NOW, "c", HASH)).isInstanceOf(CreditRefundNotApprovedException.class);
        assertThatThrownBy(() -> request.deliverCash(Optional.empty(), Optional.empty(), Optional.empty(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), cashier, NOW, "x", HASH))
                .isInstanceOf(CreditRefundNotApprovedException.class);
        CreditRefundDecision rejected = request.reject(Optional.empty(), UUID.randomUUID(), approver, RefundReason.of(TEXT), NOW,
                "d", HASH);
        assertThatThrownBy(() -> request.deliverCash(Optional.of(rejected), Optional.empty(), Optional.empty(),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), cashier, NOW, "x", HASH))
                .isInstanceOf(CreditRefundAlreadyDecidedException.class);
    }

    @Test
    void aRefundIsDeliveredOnceAndNeverAfterItsCancellation() {
        CreditRefundRequest request = open(PaymentMethod.CASH, "10.00");
        CreditRefundDecision approved = approval(request, NOW.plusSeconds(5));
        CreditRefundDelivery delivered = cashDeliveryOf(request, approved);

        assertThat(delivered.cashSessionId()).isNotNull();
        assertThat(delivered.transfer()).isNull();
        assertThatThrownBy(() -> request.deliverCash(Optional.of(approved), Optional.empty(), Optional.of(delivered),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), cashier, NOW, "x-2", HASH))
                .isInstanceOf(CreditRefundAlreadyDecidedException.class);
        CreditRefundCancellation cancelled = cancellationOf(request, approved);
        assertThatThrownBy(() -> request.deliverCash(Optional.of(approved), Optional.of(cancelled), Optional.empty(),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), cashier, NOW, "x-3", HASH))
                .isInstanceOf(CreditRefundAlreadyDecidedException.class);
    }

    @Test
    void theTransferIsDeliveredWithItsBankAndReferenceAndTheRouteMustMatchTheMethod() {
        CreditRefundRequest transfer = open(PaymentMethod.BANK_TRANSFER, "10.00");
        CreditRefundDecision approved = approval(transfer, NOW.plusSeconds(5));

        CreditRefundDelivery delivered = transfer.deliverTransfer(Optional.of(approved), Optional.empty(), Optional.empty(),
                UUID.randomUUID(), UUID.randomUUID(), TransferReference.of("TRF-000123", "BAC Credomatic"), cashier,
                NOW.plusSeconds(60), "x-1", HASH);

        assertThat(delivered.cashSessionId()).isNull();
        assertThat(delivered.cashMovementId()).isNull();
        assertThat(delivered.transfer().bankName()).isEqualTo("BAC Credomatic");
        assertThat(delivered.toString()).doesNotContain("TRF-000123");
        assertThatThrownBy(() -> transfer.deliverCash(Optional.of(approved), Optional.empty(), Optional.empty(), UUID.randomUUID(),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), cashier, NOW, "x", HASH))
                .isInstanceOf(InvalidPaymentsValueException.class);
        CreditRefundRequest cash = open(PaymentMethod.CASH, "10.00");
        CreditRefundDecision cashApproved = approval(cash, NOW.plusSeconds(5));
        assertThatThrownBy(() -> cash.deliverTransfer(Optional.of(cashApproved), Optional.empty(), Optional.empty(),
                UUID.randomUUID(), UUID.randomUUID(), TransferReference.of("TRF-000123", "BAC Credomatic"), cashier, NOW, "x",
                HASH)).isInstanceOf(InvalidPaymentsValueException.class);
    }

    @Test
    void aDeliveryIsEitherCashOrTransferNeverBoth() {
        UUID session = UUID.randomUUID();
        UUID movement = UUID.randomUUID();
        TransferReference reference = TransferReference.of("TRF-000123", "BAC Credomatic");

        assertThatThrownBy(() -> new CreditRefundDelivery(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), session,
                movement, reference, cashier, NOW, "x", HASH)).isInstanceOf(InvalidPaymentsValueException.class);
        assertThatThrownBy(() -> new CreditRefundDelivery(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), null, null,
                null, cashier, NOW, "x", HASH)).isInstanceOf(InvalidPaymentsValueException.class);
        assertThatThrownBy(() -> new CreditRefundDelivery(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), session,
                null, null, cashier, NOW, "x", HASH)).isInstanceOf(InvalidPaymentsValueException.class);
    }
}
