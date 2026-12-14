package com.confia.payments.domain;

import com.confia.kernel.Money;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * A request to transfer part or all of the credit balance of a student to a sibling, to pay the debt of the sibling
 * (docs/cortes/payments-credit-transfer.md), with a reason, made by one person and approved or rejected by ANOTHER within 72 hours. It
 * touches no account and no charge: a pending request changes nothing. Once approved, the amount leaves the credit of the source
 * student through a new ledger transaction and is applied at once to the open charges of the sibling.
 *
 * <p>The status is derived from the decision and from the clock ({@link #statusAt}). Whoever requested it never decides it
 * ({@link SelfApprovalForbiddenException}), a request decided is not decided again
 * ({@link CreditTransferAlreadyDecidedException}) and one that waited more than 72 hours is expired
 * ({@link ApprovalExpiredException}). The database repeats each rule in a trigger.
 *
 * @param amount a positive amount in HNL with at most two decimals
 * @param requestHash digest of what the request asked, to tell a replay from a different request under the same key
 */
public record CreditTransferRequest(UUID id, UUID fromStudentId, UUID toStudentId, Money amount, TransferReason reason,
        UUID requestedBy, Instant requestedAt, String requestKey, String requestHash) {

    /** A pending request waits this long for a decision; after it, it is expired (docs/03-seguridad.md, 5.3). */
    public static final Duration VALIDITY = Duration.ofHours(72);

    public CreditTransferRequest {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(fromStudentId, "fromStudentId");
        Objects.requireNonNull(toStudentId, "toStudentId");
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
     * Opens a request for an amount of the credit of a student to another student.
     *
     * @throws NotASiblingException when the two students are the same one
     * @throws InvalidPaymentsValueException when the amount is not positive, not in HNL or has more than two decimals
     */
    public static CreditTransferRequest open(UUID id, UUID fromStudentId, UUID toStudentId, Money amount, TransferReason reason,
            UUID requestedBy, Instant requestedAt, String requestKey, String requestHash) {
        Objects.requireNonNull(fromStudentId, "fromStudentId");
        Objects.requireNonNull(toStudentId, "toStudentId");
        if (fromStudentId.equals(toStudentId)) {
            throw new NotASiblingException();
        }
        return new CreditTransferRequest(id, fromStudentId, toStudentId, PaymentAmounts.requireValid(amount), reason,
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

    /** Whether this request answers the one asked: the same hash means the same actor, the same students, amount and reason. */
    public boolean answers(String hash) {
        return requestHash.equals(hash);
    }

    /** The status at {@code now}: the decision decides; without one the request is pending until it expires. */
    public TransferStatus statusAt(CreditTransferDecision decision, Instant now) {
        if (decision != null) {
            return decision.kind().leadsTo();
        }
        return expiredAt(now) ? TransferStatus.EXPIRED : TransferStatus.PENDING;
    }

    /** Whoever requested it never decides it: the one check that needs no lock and no read, so it comes first. */
    public void requireNotRequester(UUID approver) {
        if (Objects.requireNonNull(approver, "approver").equals(requestedBy)) {
            throw new SelfApprovalForbiddenException();
        }
    }

    /**
     * The approval: another person decides, within 72 hours, on a request nobody decided; the CREDIT_TRANSFER it posted is named.
     */
    public CreditTransferDecision approve(Optional<CreditTransferDecision> existing, UUID decisionId, UUID approver, Instant now,
            UUID ledgerTransactionId, String key, String hash) {
        requireDecidable(existing, approver, now);
        Objects.requireNonNull(ledgerTransactionId, "ledgerTransactionId");
        return new CreditTransferDecision(decisionId, id, TransferDecisionKind.APPROVED, null, ledgerTransactionId, approver, now,
                key, hash);
    }

    /** The rejection with its reason, under the same conditions as the approval. */
    public CreditTransferDecision reject(Optional<CreditTransferDecision> existing, UUID decisionId, UUID approver,
            TransferReason because, Instant now, String key, String hash) {
        requireDecidable(existing, approver, now);
        Objects.requireNonNull(because, "because");
        return new CreditTransferDecision(decisionId, id, TransferDecisionKind.REJECTED, because, null, approver, now, key, hash);
    }

    /** What both decisions need first: the decider is another person, nobody decided before and the time is not over. */
    public void requireDecidable(Optional<CreditTransferDecision> existing, UUID approver, Instant now) {
        Objects.requireNonNull(existing, "existing");
        Objects.requireNonNull(now, "now");
        requireNotRequester(approver);
        if (existing.isPresent()) {
            throw new CreditTransferAlreadyDecidedException();
        }
        if (expiredAt(now)) {
            throw new ApprovalExpiredException();
        }
    }

    /** The reason may name a person: it never reaches a log through this method. */
    @Override
    public String toString() {
        return "CreditTransferRequest[id=" + id + ", fromStudentId=" + fromStudentId + ", toStudentId=" + toStudentId + "]";
    }
}
