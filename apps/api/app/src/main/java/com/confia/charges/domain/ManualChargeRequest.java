package com.confia.charges.domain;

import com.confia.kernel.CurrencyCode;
import com.confia.kernel.Money;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * A request for a charge outside the plan, as the owner decided it (docs/cortes/charges-manual-charges.md): the concept, the month,
 * the base amount, the due date and a reason, made by one person and approved or rejected by ANOTHER within 72 hours. It touches no
 * account: a pending request is not a charge. The server computed the tax when it was requested and the approval must find it again
 * ({@link #requireTermsOf}); the total is the base plus the tax, with no discount (INV-09, INV-10).
 *
 * <p>Nothing here is edited. The request is born once; the decision is another record, and the status is derived from it and from
 * the clock ({@link #statusAt}). Whoever requested it never decides it ({@link SelfApprovalForbiddenException}), a request decided
 * is not decided again ({@link ManualChargeAlreadyDecidedException}) and one that waited more than 72 hours is expired ({@link
 * ApprovalExpiredException}). The database repeats each of these rules in a trigger.
 *
 * @param conceptCategory the category of the concept when it was requested: the charge keeps a copy, so the approval compares it
 * @param tax the tax as it was computed when the request was made
 * @param requestHash digest of what the request asked, to tell a replay from a different request under the same key
 */
public record ManualChargeRequest(UUID id, UUID studentId, UUID paymentConceptId, String conceptCategory,
        AccrualPeriod period, ChargeAmounts amounts, ChargeTax tax, ManualChargeReason reason, UUID requestedBy,
        Instant requestedAt, String requestKey, String requestHash) {

    /** A pending request waits this long for a decision; after it, it is expired (docs/03-seguridad.md, 5.3). */
    public static final Duration VALIDITY = Duration.ofHours(72);

    /** The last day a charge can fall due, counted from the last day of its month. */
    static final int DUE_DAYS_AFTER_PERIOD = 28;

    private static final LocalDate EARLIEST = LocalDate.of(2000, 1, 1);
    private static final LocalDate LATEST = LocalDate.of(2100, 12, 31);

    public ManualChargeRequest {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(studentId, "studentId");
        Objects.requireNonNull(paymentConceptId, "paymentConceptId");
        Objects.requireNonNull(conceptCategory, "conceptCategory");
        Objects.requireNonNull(period, "period");
        Objects.requireNonNull(amounts, "amounts");
        Objects.requireNonNull(tax, "tax");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(requestedBy, "requestedBy");
        Objects.requireNonNull(requestedAt, "requestedAt");
        Objects.requireNonNull(requestKey, "requestKey");
        Objects.requireNonNull(requestHash, "requestHash");
        if (!amounts.discount().isZero() || !amounts.tax().equals(tax.amount()) || period.start().isBefore(EARLIEST)
                || period.start().isAfter(LATEST) || period.dueOn().isAfter(period.end().plusDays(DUE_DAYS_AFTER_PERIOD))) {
            throw new InvalidChargesValueException();
        }
    }

    /**
     * Opens a request: the month of {@code periodStart} (its first day), the base amount and the tax the server computed for it, with
     * no discount. The base must be positive, in the minor unit of its currency (HNL or USD, the two the kernel knows), and the due date between the
     * first day of the month and 28 days after its last day.
     *
     * @throws InvalidChargesValueException when a value breaks the rule it must keep
     */
    public static ManualChargeRequest open(UUID id, UUID studentId, UUID paymentConceptId, String conceptCategory,
            LocalDate periodStart, LocalDate dueOn, Money base, ChargeTax tax, ManualChargeReason reason, UUID requestedBy,
            Instant requestedAt, String requestKey, String requestHash) {
        Objects.requireNonNull(periodStart, "periodStart");
        Objects.requireNonNull(dueOn, "dueOn");
        Objects.requireNonNull(base, "base");
        Objects.requireNonNull(tax, "tax");
        AccrualPeriod period = periodOf(periodStart, dueOn);
        if (tax.amount().currency() != base.currency()) {
            throw new InvalidChargesValueException();
        }
        ChargeAmounts amounts = ChargeAmounts.of(base, Money.zero(base.currency()), tax.amount());
        return new ManualChargeRequest(id, studentId, paymentConceptId, conceptCategory, period, amounts, tax, reason,
                requestedBy, requestedAt, requestKey, requestHash);
    }

    /** The calendar month that starts on {@code periodStart}, with the date its charge falls due. */
    public static AccrualPeriod periodOf(LocalDate periodStart, LocalDate dueOn) {
        YearMonth month = YearMonth.from(periodStart);
        return new AccrualPeriod(periodStart, month.atEndOfMonth(), dueOn, month.toString());
    }

    /** The currency of the three amounts. */
    public CurrencyCode currency() {
        return amounts.base().currency();
    }

    /** The last instant at which the request is still pending: 72 hours after it was made. */
    public Instant expiresAt() {
        return requestedAt.plus(VALIDITY);
    }

    /** Whether more than 72 hours have passed since the request was made; exactly 72 hours is still in time. */
    public boolean expiredAt(Instant now) {
        return now.isAfter(expiresAt());
    }

    /** Whether this request answers the one asked: the same hash means the same actor, the same terms and the same reason. */
    public boolean answers(String hash) {
        return requestHash.equals(hash);
    }

    /** The status at {@code now}: the decision decides; without one the request is pending until it expires. */
    public ManualChargeStatus statusAt(ManualChargeDecision decision, Instant now) {
        if (decision != null) {
            return decision.kind().leadsTo();
        }
        return expiredAt(now) ? ManualChargeStatus.EXPIRED : ManualChargeStatus.PENDING;
    }

    /**
     * The approval: another person decides, within 72 hours, on a request nobody decided, and the charge it creates is named.
     *
     * @throws SelfApprovalForbiddenException when the approver is the one who requested it
     * @throws ManualChargeAlreadyDecidedException when a decision exists
     * @throws ApprovalExpiredException when more than 72 hours passed
     */
    public ManualChargeDecision approve(Optional<ManualChargeDecision> existing, UUID decisionId, UUID approver, Instant now,
            UUID chargeId, String key, String hash) {
        requireDecidable(existing, approver, now);
        Objects.requireNonNull(chargeId, "chargeId");
        return new ManualChargeDecision(decisionId, id, ManualChargeDecisionKind.APPROVED, null, chargeId, approver, now,
                key, hash);
    }

    /**
     * The rejection with its reason, under the same conditions as the approval.
     *
     * @throws SelfApprovalForbiddenException when the one who rejects is the one who requested it
     * @throws ManualChargeAlreadyDecidedException when a decision exists
     * @throws ApprovalExpiredException when more than 72 hours passed
     */
    public ManualChargeDecision reject(Optional<ManualChargeDecision> existing, UUID decisionId, UUID approver,
            ManualChargeReason because, Instant now, String key, String hash) {
        requireDecidable(existing, approver, now);
        Objects.requireNonNull(because, "because");
        return new ManualChargeDecision(decisionId, id, ManualChargeDecisionKind.REJECTED, because, null, approver, now,
                key, hash);
    }

    /** What both decisions need first: the decider is another person, nobody decided before and the time is not over. */
    public void requireDecidable(Optional<ManualChargeDecision> existing, UUID approver, Instant now) {
        Objects.requireNonNull(existing, "existing");
        Objects.requireNonNull(approver, "approver");
        Objects.requireNonNull(now, "now");
        if (approver.equals(requestedBy)) {
            throw new SelfApprovalForbiddenException();
        }
        if (existing.isPresent()) {
            throw new ManualChargeAlreadyDecidedException();
        }
        if (expiredAt(now)) {
            throw new ApprovalExpiredException();
        }
    }

    /**
     * The approval is for the terms that were shown: the tax computed again today, and the category of the concept, must be the ones
     * of the request.
     *
     * @throws ManualChargeTermsChangedException when the tax or the category differ
     */
    public void requireTermsOf(ChargeTax currentTax, String currentCategory) {
        if (!tax.equals(Objects.requireNonNull(currentTax, "currentTax"))
                || !conceptCategory.equals(Objects.requireNonNull(currentCategory, "currentCategory"))) {
            throw new ManualChargeTermsChangedException();
        }
    }

    /** The reason may name a person: it never reaches a log through this method. */
    @Override
    public String toString() {
        return "ManualChargeRequest[id=" + id + ", studentId=" + studentId + "]";
    }
}
