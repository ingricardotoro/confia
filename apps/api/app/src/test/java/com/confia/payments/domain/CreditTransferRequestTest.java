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

/** The request and the decision of the transfer of a credit balance (docs/cortes/payments-credit-transfer.md), without a database. */
class CreditTransferRequestTest {

    private static final Instant NOW = Instant.parse("2027-02-10T18:00:00Z");
    private static final String HASH = "a".repeat(64);
    private static final String TEXT = "El saldo a favor paga la mensualidad del hermano";

    private final UUID requester = UUID.randomUUID();
    private final UUID approver = UUID.randomUUID();
    private final UUID from = UUID.randomUUID();
    private final UUID to = UUID.randomUUID();

    private static Money hnl(String amount) {
        return Money.of(amount, CurrencyCode.HNL);
    }

    private CreditTransferRequest open(String amount) {
        return CreditTransferRequest.open(UUID.randomUUID(), from, to, hnl(amount), TransferReason.of(TEXT), requester, NOW, "k",
                HASH);
    }

    private CreditTransferDecision approval(CreditTransferRequest request, Instant at) {
        return request.approve(Optional.empty(), UUID.randomUUID(), approver, at, UUID.randomUUID(), "d-1", HASH);
    }

    @Test
    void aRequestKeepsItsStudentsAmountAndReasonAndIsPendingUntilItExpires() {
        CreditTransferRequest request = open("300.00");

        assertThat(request.fromStudentId()).isEqualTo(from);
        assertThat(request.toStudentId()).isEqualTo(to);
        assertThat(request.amount()).isEqualTo(hnl("300.00"));
        assertThat(request.statusAt(null, NOW)).isEqualTo(TransferStatus.PENDING);
        assertThat(request.expiresAt()).isEqualTo(NOW.plus(Duration.ofHours(72)));
    }

    @Test
    void theSameStudentIsNotASibling() {
        assertThatThrownBy(() -> CreditTransferRequest.open(UUID.randomUUID(), from, from, hnl("1.00"),
                TransferReason.of(TEXT), requester, NOW, "k", HASH)).isInstanceOf(NotASiblingException.class);
    }

    @Test
    void theAmountIsPositiveInHnlAndInTheMinorUnit() {
        assertThatThrownBy(() -> open("0.00")).isInstanceOf(InvalidPaymentsValueException.class);
        assertThatThrownBy(() -> open("-1.00")).isInstanceOf(InvalidPaymentsValueException.class);
        assertThatThrownBy(() -> open("1.005")).isInstanceOf(InvalidPaymentsValueException.class);
        assertThatThrownBy(() -> CreditTransferRequest.open(UUID.randomUUID(), from, to,
                Money.of("1.00", CurrencyCode.USD), TransferReason.of(TEXT), requester, NOW, "k", HASH))
                .isInstanceOf(InvalidPaymentsValueException.class);
        assertThat(open("0.01").amount()).isEqualTo(hnl("0.01"));
    }

    @Test
    void theReasonHasBetween20And500CharactersWithoutControlCharacters() {
        assertThatThrownBy(() -> TransferReason.of("corto")).isInstanceOf(InvalidPaymentsValueException.class);
        assertThatThrownBy(() -> TransferReason.of("x".repeat(501))).isInstanceOf(InvalidPaymentsValueException.class);
        assertThatThrownBy(() -> TransferReason.of(null)).isInstanceOf(InvalidPaymentsValueException.class);
        assertThatThrownBy(() -> TransferReason.of("x".repeat(19) + "\n")).isInstanceOf(InvalidPaymentsValueException.class);
        assertThat(TransferReason.of("x".repeat(20)).length()).isEqualTo(20);
        assertThat(TransferReason.of("x".repeat(500)).length()).isEqualTo(500);
        assertThat(TransferReason.of(TEXT)).hasToString("TransferReason[length=" + TEXT.length() + "]");
    }

    @Test
    void whoRequestedItNeverApprovesOrRejectsItAndNoLookupIsNeededToKnow() {
        CreditTransferRequest request = open("10.00");

        assertThatThrownBy(() -> request.approve(Optional.empty(), UUID.randomUUID(), requester, NOW, UUID.randomUUID(), "d", HASH))
                .isInstanceOf(SelfApprovalForbiddenException.class);
        assertThatThrownBy(() -> request.reject(Optional.empty(), UUID.randomUUID(), requester, TransferReason.of(TEXT), NOW,
                "d", HASH)).isInstanceOf(SelfApprovalForbiddenException.class);
    }

    @Test
    void anotherPersonApprovesWithinTheWindowAndTheDecisionNamesTheLedgerTransaction() {
        CreditTransferRequest request = open("10.00");
        UUID posted = UUID.randomUUID();

        CreditTransferDecision decision = request.approve(Optional.empty(), UUID.randomUUID(), approver, NOW.plusSeconds(60),
                posted, "d-1", HASH);

        assertThat(decision.kind()).isEqualTo(TransferDecisionKind.APPROVED);
        assertThat(decision.ledgerTransactionId()).isEqualTo(posted);
        assertThat(decision.reason()).isNull();
        assertThat(request.statusAt(decision, NOW.plusSeconds(61))).isEqualTo(TransferStatus.APPROVED);
    }

    @Test
    void aRejectionCarriesItsReasonAndLeadsToRejected() {
        CreditTransferRequest request = open("10.00");

        CreditTransferDecision decision = request.reject(Optional.empty(), UUID.randomUUID(), approver, TransferReason.of(TEXT),
                NOW.plusSeconds(60), "d-1", HASH);

        assertThat(decision.kind()).isEqualTo(TransferDecisionKind.REJECTED);
        assertThat(decision.reason().text()).isEqualTo(TEXT);
        assertThat(decision.ledgerTransactionId()).isNull();
        assertThat(request.statusAt(decision, NOW.plusSeconds(61))).isEqualTo(TransferStatus.REJECTED);
    }

    @Test
    void exactly72HoursIsStillInTimeAndOneMicrosecondMoreIsExpired() {
        CreditTransferRequest request = open("10.00");
        Instant limit = NOW.plus(Duration.ofHours(72));

        assertThat(request.expiredAt(limit)).isFalse();
        assertThat(approval(request, limit).kind()).isEqualTo(TransferDecisionKind.APPROVED);
        Instant late = limit.plusNanos(1_000);
        assertThat(request.expiredAt(late)).isTrue();
        assertThat(request.statusAt(null, late)).isEqualTo(TransferStatus.EXPIRED);
        assertThatThrownBy(() -> approval(request, late)).isInstanceOf(ApprovalExpiredException.class);
    }

    @Test
    void aRequestDecidedIsNotDecidedAgain() {
        CreditTransferRequest request = open("10.00");
        CreditTransferDecision first = approval(request, NOW.plusSeconds(1));

        assertThatThrownBy(() -> request.approve(Optional.of(first), UUID.randomUUID(), approver, NOW.plusSeconds(2),
                UUID.randomUUID(), "d-2", HASH)).isInstanceOf(CreditTransferAlreadyDecidedException.class);
        assertThatThrownBy(() -> request.reject(Optional.of(first), UUID.randomUUID(), approver, TransferReason.of(TEXT),
                NOW.plusSeconds(2), "d-2", HASH)).isInstanceOf(CreditTransferAlreadyDecidedException.class);
    }

    @Test
    void theDecisionShapeIsConsistent() {
        UUID id = UUID.randomUUID();

        assertThatThrownBy(() -> new CreditTransferDecision(id, id, TransferDecisionKind.APPROVED, null, null, approver, NOW,
                "k", HASH)).isInstanceOf(InvalidPaymentsValueException.class);
        assertThatThrownBy(() -> new CreditTransferDecision(id, id, TransferDecisionKind.REJECTED, null, null, approver, NOW,
                "k", HASH)).isInstanceOf(InvalidPaymentsValueException.class);
        assertThatThrownBy(() -> new CreditTransferDecision(id, id, TransferDecisionKind.REJECTED, TransferReason.of(TEXT), id,
                approver, NOW, "k", HASH)).isInstanceOf(InvalidPaymentsValueException.class);
    }

    @Test
    void timesAreKeptInMicrosecondsLikeTheDatabaseAndTextNeverReachesToString() {
        Instant nanos = Instant.parse("2027-02-10T18:00:00.123456789Z");
        CreditTransferRequest request = CreditTransferRequest.open(UUID.randomUUID(), from, to, hnl("5.00"),
                TransferReason.of(TEXT), requester, nanos, "k", HASH);

        assertThat(request.requestedAt()).isEqualTo(Instant.parse("2027-02-10T18:00:00.123456Z"));
        assertThat(request.toString()).doesNotContain("saldo").doesNotContain(TEXT);
        assertThat(request.answers(HASH)).isTrue();
        assertThat(request.answers("b".repeat(64))).isFalse();
        assertThat(approval(request, nanos).decidedAt()).isEqualTo(Instant.parse("2027-02-10T18:00:00.123456Z"));
    }

    @Test
    void theOpenChargesCoverAndSumInTheDomain() {
        OpenCharge charge = new OpenCharge(UUID.randomUUID(), null, null, java.time.LocalDate.parse("2027-02-01"),
                java.time.LocalDate.parse("2027-02-10"), hnl("800.00"), hnl("100.00"), hnl("50.00"));

        assertThat(charge.pending()).isEqualTo(hnl("650.00"));
        assertThat(charge.covering(hnl("150.00")).pending()).isEqualTo(hnl("500.00"));
        assertThat(OpenCharge.pendingTotal(CurrencyCode.HNL, java.util.List.of(charge, charge.covering(hnl("650.00")))))
                .isEqualTo(hnl("650.00"));
        assertThat(OpenCharge.pendingTotal(CurrencyCode.HNL, java.util.List.of()).isZero()).isTrue();
    }
}
