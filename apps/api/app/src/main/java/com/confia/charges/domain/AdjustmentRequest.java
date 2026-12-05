package com.confia.charges.domain;

import com.confia.kernel.CurrencyCode;
import com.confia.kernel.Money;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * A request to reduce what is owed on ONE charge, in favor of the student (docs/cortes/charges-adjustments.md): an amount above zero,
 * in the currency of the charge, up to what is outstanding, with a reason, made by one person and approved or rejected by ANOTHER
 * within 72 hours. It touches no account: a pending request changes nothing. The charge is never edited (INV-47); once approved, the
 * adjustment is a new ledger transaction and what is outstanding on the charge is derived from it ({@link ChargeBalance}).
 *
 * <p>The status is derived from the decision and from the clock ({@link #statusAt}). Whoever requested it never decides it
 * ({@link SelfApprovalForbiddenException}), a request decided is not decided again ({@link AdjustmentAlreadyDecidedException}) and
 * one that waited more than 72 hours is expired ({@link ApprovalExpiredException}). The database repeats each rule in a trigger.
 *
 * @param requestHash digest of what the request asked, to tell a replay from a different request under the same key
 */
public record AdjustmentRequest(UUID id, UUID chargeId, UUID studentId, Money amount, ManualChargeReason reason,
        UUID requestedBy, Instant requestedAt, String requestKey, String requestHash) {

    /** A pending request waits this long for a decision; after it, it is expired (docs/03-seguridad.md, 5.3). */
    public static final Duration VALIDITY = Duration.ofHours(72);

    public AdjustmentRequest {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(chargeId, "chargeId");
        Objects.requireNonNull(studentId, "studentId");
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(requestedBy, "requestedBy");
        Objects.requireNonNull(requestedAt, "requestedAt");
        Objects.requireNonNull(requestKey, "requestKey");
        Objects.requireNonNull(requestHash, "requestHash");
        requireValidAmount(amount);
    }

    /**
     * Opens a request on an active charge, for an amount in its currency that does not exceed what is outstanding on it.
     *
     * @throws InvalidChargesValueException when the amount is zero, negative, beyond the minor unit or in another currency
     * @throws ChargeNotAdjustableException when the charge is voided
     * @throws AdjustmentExceedsBalanceException when the amount is above what is outstanding
     */
    public static AdjustmentRequest open(UUID id, AdjustableCharge charge, ChargeBalance balance, Money amount,
            ManualChargeReason reason, UUID requestedBy, Instant requestedAt, String requestKey, String requestHash) {
        Objects.requireNonNull(charge, "charge");
        Objects.requireNonNull(amount, "amount");
        requireValidAmount(amount);
        if (amount.currency() != charge.total().currency()) {
            throw new InvalidChargesValueException();
        }
        AdjustmentRequest request = new AdjustmentRequest(id, charge.id(), charge.studentId(), amount, reason, requestedBy,
                requestedAt, requestKey, requestHash);
        request.requireCoveredBy(charge, balance);
        return request;
    }

    private static void requireValidAmount(Money amount) {
        if (!amount.isPositive() || !amount.equals(amount.roundToMinorUnit(RoundingMode.HALF_UP))) {
            throw new InvalidChargesValueException();
        }
    }

    /** The currency of the amount. */
    public CurrencyCode currency() {
        return amount.currency();
    }

    /** The last instant at which the request is still pending: 72 hours after it was made. */
    public Instant expiresAt() {
        return requestedAt.plus(VALIDITY);
    }

    /** Whether more than 72 hours have passed since the request was made; exactly 72 hours is still in time. */
    public boolean expiredAt(Instant now) {
        return now.isAfter(expiresAt());
    }

    /** Whether this request answers the one asked: the same hash means the same actor, the same charge, amount and reason. */
    public boolean answers(String hash) {
        return requestHash.equals(hash);
    }

    /** The status at {@code now}: the decision decides; without one the request is pending until it expires. */
    public ManualChargeStatus statusAt(AdjustmentDecision decision, Instant now) {
        if (decision != null) {
            return decision.kind().leadsTo();
        }
        return expiredAt(now) ? ManualChargeStatus.EXPIRED : ManualChargeStatus.PENDING;
    }

    /**
     * The charge is active and the amount does not exceed what is outstanding on it: checked at the request and again, under the lock of
     * the student sub-account, when it is approved.
     *
     * @throws ChargeNotAdjustableException when the charge is voided
     * @throws AdjustmentExceedsBalanceException when the amount is above what is outstanding
     */
    public void requireCoveredBy(AdjustableCharge charge, ChargeBalance balance) {
        Objects.requireNonNull(charge, "charge");
        Objects.requireNonNull(balance, "balance");
        if (charge.voided()) {
            throw new ChargeNotAdjustableException();
        }
        if (amount.isGreaterThan(balance.outstanding())) {
            throw new AdjustmentExceedsBalanceException();
        }
    }

    /** Whoever requested it never decides it: the one check that needs no lock and no read, so it comes first. */
    public void requireNotRequester(UUID approver) {
        if (Objects.requireNonNull(approver, "approver").equals(requestedBy)) {
            throw new SelfApprovalForbiddenException();
        }
    }

    /**
     * The approval: another person decides, within 72 hours, on a request nobody decided, and the ledger transaction it posted is named.
     *
     * @throws SelfApprovalForbiddenException when the approver is the one who requested it
     * @throws AdjustmentAlreadyDecidedException when a decision exists
     * @throws ApprovalExpiredException when more than 72 hours passed
     */
    public AdjustmentDecision approve(Optional<AdjustmentDecision> existing, UUID decisionId, UUID approver, Instant now,
            UUID ledgerTransactionId, String key, String hash) {
        requireDecidable(existing, approver, now);
        Objects.requireNonNull(ledgerTransactionId, "ledgerTransactionId");
        return new AdjustmentDecision(decisionId, id, ManualChargeDecisionKind.APPROVED, null, ledgerTransactionId, approver,
                now, key, hash);
    }

    /** The rejection with its reason, under the same conditions as the approval. */
    public AdjustmentDecision reject(Optional<AdjustmentDecision> existing, UUID decisionId, UUID approver,
            ManualChargeReason because, Instant now, String key, String hash) {
        requireDecidable(existing, approver, now);
        Objects.requireNonNull(because, "because");
        return new AdjustmentDecision(decisionId, id, ManualChargeDecisionKind.REJECTED, because, null, approver, now, key,
                hash);
    }

    /** What both decisions need first: the decider is another person, nobody decided before and the time is not over. */
    public void requireDecidable(Optional<AdjustmentDecision> existing, UUID approver, Instant now) {
        Objects.requireNonNull(existing, "existing");
        Objects.requireNonNull(now, "now");
        requireNotRequester(approver);
        if (existing.isPresent()) {
            throw new AdjustmentAlreadyDecidedException();
        }
        if (expiredAt(now)) {
            throw new ApprovalExpiredException();
        }
    }

    /** The reason may name a person: it never reaches a log through this method. */
    @Override
    public String toString() {
        return "AdjustmentRequest[id=" + id + ", chargeId=" + chargeId + "]";
    }
}
