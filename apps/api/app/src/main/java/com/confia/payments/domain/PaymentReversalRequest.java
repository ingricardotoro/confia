package com.confia.payments.domain;

import com.confia.kernel.Money;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * A request to reverse ONE confirmed payment in full (docs/cortes/payments-reversal.md), with a reason, made by one person and
 * approved or rejected by ANOTHER within 72 hours. It touches no account and no cash: a pending request changes nothing. The payment
 * is never edited; once approved, the reversal is a new ledger transaction and the status of the payment moves to reversed.
 *
 * <p>The status is derived from the decision and from the clock ({@link #statusAt}). Whoever requested it never decides it
 * ({@link SelfApprovalForbiddenException}), a request decided is not decided again
 * ({@link PaymentReversalAlreadyDecidedException}) and one that waited more than 72 hours is expired
 * ({@link ApprovalExpiredException}). The database repeats each rule in a trigger.
 *
 * @param amount the amount of the payment: a reversal is never partial (ADR-0007)
 * @param requestHash digest of what the request asked, to tell a replay from a different request under the same key
 */
public record PaymentReversalRequest(UUID id, UUID paymentId, UUID studentId, Money amount, ReversalReason reason,
        UUID requestedBy, Instant requestedAt, String requestKey, String requestHash) {

    /** A pending request waits this long for a decision; after it, it is expired (docs/03-seguridad.md, 5.3). */
    public static final Duration VALIDITY = Duration.ofHours(72);

    public PaymentReversalRequest {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(paymentId, "paymentId");
        Objects.requireNonNull(studentId, "studentId");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(requestedBy, "requestedBy");
        Objects.requireNonNull(requestedAt, "requestedAt");
        Objects.requireNonNull(requestKey, "requestKey");
        Objects.requireNonNull(requestHash, "requestHash");
    }

    /**
     * Opens a request for a confirmed payment, for the whole of its amount.
     *
     * @throws PaymentNotReversibleException when the payment is not confirmed
     */
    public static PaymentReversalRequest open(UUID id, Payment payment, ReversalReason reason, UUID requestedBy,
            Instant requestedAt, String requestKey, String requestHash) {
        Objects.requireNonNull(payment, "payment");
        payment.requireReversible();
        return new PaymentReversalRequest(id, payment.id(), payment.studentId(), payment.amount(), reason, requestedBy,
                requestedAt, requestKey, requestHash);
    }

    /** The last instant at which the request is still pending: 72 hours after it was made. */
    public Instant expiresAt() {
        return requestedAt.plus(VALIDITY);
    }

    /** Whether more than 72 hours have passed since the request was made; exactly 72 hours is still in time. */
    public boolean expiredAt(Instant now) {
        return now.isAfter(expiresAt());
    }

    /** Whether this request answers the one asked: the same hash means the same actor, the same payment and reason. */
    public boolean answers(String hash) {
        return requestHash.equals(hash);
    }

    /** The status at {@code now}: the decision decides; without one the request is pending until it expires. */
    public ReversalStatus statusAt(PaymentReversalDecision decision, Instant now) {
        if (decision != null) {
            return decision.kind().leadsTo();
        }
        return expiredAt(now) ? ReversalStatus.EXPIRED : ReversalStatus.PENDING;
    }

    /** Whoever requested it never decides it: the one check that needs no lock and no read, so it comes first. */
    public void requireNotRequester(UUID approver) {
        if (Objects.requireNonNull(approver, "approver").equals(requestedBy)) {
            throw new SelfApprovalForbiddenException();
        }
    }

    /**
     * The approval: another person decides, within 72 hours, on a request nobody decided, for a payment that is still confirmed; the
     * REVERSAL it posted is named and, for cash, the payment_out movement.
     *
     * @param cashMovementId the movement a cash payment left; {@code null} for a transfer
     */
    public PaymentReversalDecision approve(Optional<PaymentReversalDecision> existing, Payment payment, UUID decisionId,
            UUID approver, Instant now, UUID ledgerTransactionId, UUID cashMovementId, String key, String hash) {
        requireDecidable(existing, approver, now);
        Objects.requireNonNull(payment, "payment").requireReversible();
        Objects.requireNonNull(ledgerTransactionId, "ledgerTransactionId");
        return new PaymentReversalDecision(decisionId, id, ReversalDecisionKind.APPROVED, null, ledgerTransactionId,
                cashMovementId, approver, now, key, hash);
    }

    /** The rejection with its reason, under the same conditions as the approval but for the state of the payment. */
    public PaymentReversalDecision reject(Optional<PaymentReversalDecision> existing, UUID decisionId, UUID approver,
            ReversalReason because, Instant now, String key, String hash) {
        requireDecidable(existing, approver, now);
        Objects.requireNonNull(because, "because");
        return new PaymentReversalDecision(decisionId, id, ReversalDecisionKind.REJECTED, because, null, null, approver, now,
                key, hash);
    }

    /** What both decisions need first: the decider is another person, nobody decided before and the time is not over. */
    public void requireDecidable(Optional<PaymentReversalDecision> existing, UUID approver, Instant now) {
        Objects.requireNonNull(existing, "existing");
        Objects.requireNonNull(now, "now");
        requireNotRequester(approver);
        if (existing.isPresent()) {
            throw new PaymentReversalAlreadyDecidedException();
        }
        if (expiredAt(now)) {
            throw new ApprovalExpiredException();
        }
    }

    /** The reason may name a person: it never reaches a log through this method. */
    @Override
    public String toString() {
        return "PaymentReversalRequest[id=" + id + ", paymentId=" + paymentId + "]";
    }
}
