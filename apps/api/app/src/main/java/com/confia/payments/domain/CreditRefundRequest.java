package com.confia.payments.domain;

import com.confia.kernel.Money;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * A request to refund part or all of the credit balance of a student to a guardian, in cash or by bank transfer
 * (docs/cortes/payments-credit-refund.md), with a reason, made by one person and approved or rejected by ANOTHER within 72 hours.
 * It touches no account and no payment: a pending request changes nothing. Once approved, the amount is reserved from the payments
 * of the student; the money leaves only when the refund is delivered, which posts the ledger entry (and, for cash, the movement of
 * the cashier), and an approved refund that was not delivered can be cancelled, which releases the reservation.
 *
 * <p>The status is derived from the records of the request and from the clock ({@link #statusAt}). Whoever requested it never
 * decides it ({@link SelfApprovalForbiddenException}), a request decided is not decided again ({@link
 * CreditRefundAlreadyDecidedException}) and one that waited more than 72 hours is expired ({@link ApprovalExpiredException}). The
 * database repeats each rule in a trigger.
 *
 * @param method how the money leaves: cash or bank transfer
 * @param amount a positive amount in HNL with at most two decimals
 * @param requestHash digest of what the request asked, to tell a replay from a different request under the same key
 */
public record CreditRefundRequest(UUID id, UUID studentId, UUID guardianId, PaymentMethod method, Money amount,
        RefundReason reason, UUID requestedBy, Instant requestedAt, String requestKey, String requestHash) {

    /** A pending request waits this long for a decision; after it, it is expired (docs/03-seguridad.md, 5.3). */
    public static final Duration VALIDITY = Duration.ofHours(72);

    public CreditRefundRequest {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(studentId, "studentId");
        Objects.requireNonNull(guardianId, "guardianId");
        Objects.requireNonNull(method, "method");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(requestedBy, "requestedBy");
        Objects.requireNonNull(requestedAt, "requestedAt");
        // The database keeps microseconds: the answer to the request and the answer to its replay must be the same instant.
        requestedAt = requestedAt.truncatedTo(ChronoUnit.MICROS);
        Objects.requireNonNull(requestKey, "requestKey");
        Objects.requireNonNull(requestHash, "requestHash");
    }

    /**
     * Opens a request for an amount of the credit of a student to be given to a guardian.
     *
     * @throws InvalidPaymentsValueException when the amount is not positive, not in HNL or has more than two decimals
     */
    public static CreditRefundRequest open(UUID id, UUID studentId, UUID guardianId, PaymentMethod method, Money amount,
            RefundReason reason, UUID requestedBy, Instant requestedAt, String requestKey, String requestHash) {
        return new CreditRefundRequest(id, studentId, guardianId, method, PaymentAmounts.requireValid(amount), reason,
                requestedBy, requestedAt, requestKey, requestHash);
    }

    /** The last instant at which the request is still pending: 72 hours after it was made. */
    public Instant expiresAt() {
        return requestedAt.plus(VALIDITY);
    }

    /** Whether more than 72 hours have passed since the request was made; exactly 72 hours is still in time. */
    public boolean expiredAt(Instant now) {
        return now.isAfter(expiresAt());
    }

    /** Whether this request answers the one asked: the same hash means the same actor, student, guardian, method, amount and reason. */
    public boolean answers(String hash) {
        return requestHash.equals(hash);
    }

    /**
     * The status at {@code now}: the delivery ends it, then the cancellation, then the decision; without any the request is pending
     * until it expires.
     */
    public RefundStatus statusAt(CreditRefundDecision decision, CreditRefundCancellation cancellation,
            CreditRefundDelivery delivery, Instant now) {
        if (delivery != null) {
            return RefundStatus.DELIVERED;
        }
        if (cancellation != null) {
            return RefundStatus.CANCELLED;
        }
        if (decision != null) {
            return decision.kind().leadsTo();
        }
        return expiredAt(now) ? RefundStatus.EXPIRED : RefundStatus.PENDING;
    }

    /** Whoever requested it never decides it: the one check that needs no lock and no read, so it comes first. */
    public void requireNotRequester(UUID approver) {
        if (Objects.requireNonNull(approver, "approver").equals(requestedBy)) {
            throw new SelfApprovalForbiddenException();
        }
    }

    /** The approval: another person decides, within 72 hours, on a request nobody decided. */
    public CreditRefundDecision approve(Optional<CreditRefundDecision> existing, UUID decisionId, UUID approver, Instant now,
            String key, String hash) {
        requireDecidable(existing, approver, now);
        return new CreditRefundDecision(decisionId, id, RefundDecisionKind.APPROVED, null, approver, now, key, hash);
    }

    /** The rejection with its reason, under the same conditions as the approval. */
    public CreditRefundDecision reject(Optional<CreditRefundDecision> existing, UUID decisionId, UUID approver,
            RefundReason because, Instant now, String key, String hash) {
        requireDecidable(existing, approver, now);
        Objects.requireNonNull(because, "because");
        return new CreditRefundDecision(decisionId, id, RefundDecisionKind.REJECTED, because, approver, now, key, hash);
    }

    /** What both decisions need first: the decider is another person, nobody decided before and the time is not over. */
    public void requireDecidable(Optional<CreditRefundDecision> existing, UUID approver, Instant now) {
        Objects.requireNonNull(existing, "existing");
        Objects.requireNonNull(now, "now");
        requireNotRequester(approver);
        if (existing.isPresent()) {
            throw new CreditRefundAlreadyDecidedException();
        }
        if (expiredAt(now)) {
            throw new ApprovalExpiredException();
        }
    }

    /**
     * What the cancellation and the delivery need first: the request was approved, and neither was cancelled nor delivered. The
     * time since the request does not matter any more once a person approved it.
     *
     * @throws CreditRefundNotApprovedException when nobody decided yet
     * @throws CreditRefundAlreadyDecidedException when it was rejected, cancelled or delivered
     */
    public void requireApprovedAndOpen(Optional<CreditRefundDecision> decision, Optional<CreditRefundCancellation> cancellation,
            Optional<CreditRefundDelivery> delivery) {
        Objects.requireNonNull(decision, "decision");
        Objects.requireNonNull(cancellation, "cancellation");
        Objects.requireNonNull(delivery, "delivery");
        if (delivery.isPresent() || cancellation.isPresent()
                || decision.isPresent() && decision.get().kind() != RefundDecisionKind.APPROVED) {
            throw new CreditRefundAlreadyDecidedException();
        }
        if (decision.isEmpty()) {
            throw new CreditRefundNotApprovedException();
        }
    }

    /** The cancellation of an approved refund that was not delivered, with the reason of whoever cancels it. */
    public CreditRefundCancellation cancel(Optional<CreditRefundDecision> decision, Optional<CreditRefundCancellation> cancellation,
            Optional<CreditRefundDelivery> delivery, UUID cancellationId, UUID canceller, RefundReason because, Instant now,
            String key, String hash) {
        requireApprovedAndOpen(decision, cancellation, delivery);
        Objects.requireNonNull(because, "because");
        return new CreditRefundCancellation(cancellationId, id, because, Objects.requireNonNull(canceller, "canceller"), now,
                key, hash);
    }

    /**
     * The delivery in cash: the cashier who hands the money over, with the open session and the {@code refund_out} movement it left
     * there.
     *
     * @throws InvalidPaymentsValueException when the request asked for a transfer
     */
    public CreditRefundDelivery deliverCash(Optional<CreditRefundDecision> decision,
            Optional<CreditRefundCancellation> cancellation, Optional<CreditRefundDelivery> delivery, UUID deliveryId,
            UUID ledgerTransactionId, UUID cashSessionId, UUID cashMovementId, UUID deliverer, Instant now, String key,
            String hash) {
        requireMethod(PaymentMethod.CASH);
        requireApprovedAndOpen(decision, cancellation, delivery);
        return new CreditRefundDelivery(deliveryId, id, ledgerTransactionId,
                Objects.requireNonNull(cashSessionId, "cashSessionId"), Objects.requireNonNull(cashMovementId, "cashMovementId"),
                null, deliverer, now, key, hash);
    }

    /**
     * The delivery by bank transfer: whoever made the transfer, with the bank and the reference.
     *
     * @throws InvalidPaymentsValueException when the request asked for cash
     */
    public CreditRefundDelivery deliverTransfer(Optional<CreditRefundDecision> decision,
            Optional<CreditRefundCancellation> cancellation, Optional<CreditRefundDelivery> delivery, UUID deliveryId,
            UUID ledgerTransactionId, TransferReference transfer, UUID deliverer, Instant now, String key, String hash) {
        requireMethod(PaymentMethod.BANK_TRANSFER);
        requireApprovedAndOpen(decision, cancellation, delivery);
        return new CreditRefundDelivery(deliveryId, id, ledgerTransactionId, null, null,
                Objects.requireNonNull(transfer, "transfer"), deliverer, now, key, hash);
    }

    /** The route that delivers must be the one of the method the request asked for. */
    public void requireMethod(PaymentMethod expected) {
        if (method != expected) {
            throw new InvalidPaymentsValueException();
        }
    }

    /** The reason may name a person: it never reaches a log through this method. */
    @Override
    public String toString() {
        return "CreditRefundRequest[id=" + id + ", studentId=" + studentId + ", method=" + method + "]";
    }
}
