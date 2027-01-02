package com.confia.collections.domain;

import com.confia.kernel.CurrencyCode;
import com.confia.kernel.DomainException;
import com.confia.kernel.Money;
import com.confia.kernel.Percentage;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * The late-fee rule of an institution (docs/cortes/collections-dunning-rules.md; docs/02-modelo-de-dominio.md calls it {@code
 * DunningRule}; INV-49 to INV-54 rest on what this keeps true). It says when a late fee starts ({@code graceDays} calendar days
 * after the due date), how it is set (a fixed amount, or a percentage of what is pending on the charge), the cap per charge, and
 * which scholarships are exempt. The calculation itself is {@link LateFeeCalculation}; this slice only simulates it and applies
 * nothing to the ledger.
 *
 * <p>The terms never change after registration: an operation here returns a new value with only the life cycle moved, and the
 * database refuses to change the rest. To change a term a new rule is registered; activating it closes the one in force the day
 * before its own start ({@link #closedBefore}), so there is no day without a rule nor a day with two.
 *
 * <p>Decisions of the slice: the cap is required (a late fee is never unbounded); the fixed fee and the cap are whole cents of the
 * currency of the rule (so a fee rounded to cents never exceeds the cap); a rule carries one currency; the fee is not limited by
 * the pending balance (the owner approved no such limit). The percentage has up to four decimals, the scale of {@link Percentage}.
 *
 * @param graceDays calendar days after the due date in which no fee is charged, from 0 to {@value #MAX_GRACE_DAYS}
 * @param fixedFee the fee of one charge when the type is {@code FIXED}, otherwise {@code null}
 * @param percentage the share of the pending balance when the type is {@code PERCENTAGE}, otherwise {@code null}
 * @param cap the most a charge pays in late fee, in the currency of the rule
 * @param exemptScholarshipIds the scholarships whose holders pay no late fee, sorted, without repetition
 * @param validFrom the first day of the rule, a day of Honduras
 * @param validTo the last day of the rule, only once it is closed
 * @param activatedBy who activated it, never the registrant
 * @param version advances with every change of the life cycle
 */
public record DunningRule(UUID id, int graceDays, LateFeeType feeType, Money fixedFee, Percentage percentage, Money cap,
        List<UUID> exemptScholarshipIds, LocalDate validFrom, LocalDate validTo, DunningRuleStatus status,
        UUID registeredBy, UUID activatedBy, Instant activatedAt, Instant closedAt, UUID discardedBy,
        Instant discardedAt, long version, Instant createdAt, Instant updatedAt) {

    public static final int MAX_GRACE_DAYS = 365;
    public static final int MAX_EXEMPT_SCHOLARSHIPS = 50;

    private static final LocalDate EARLIEST = LocalDate.of(2000, 1, 1);
    private static final LocalDate LATEST = LocalDate.of(2100, 12, 31);

    public DunningRule {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(registeredBy, "registeredBy");
        Objects.requireNonNull(createdAt, "createdAt");
        Objects.requireNonNull(updatedAt, "updatedAt");
        require(graceDays >= 0 && graceDays <= MAX_GRACE_DAYS);
        require(feeType != null && cap != null && validFrom != null && version >= 0);
        require(cap.isPositive() && wholeCents(cap));
        if (feeType == LateFeeType.FIXED) {
            require(fixedFee != null && percentage == null);
            require(fixedFee.isPositive() && wholeCents(fixedFee) && fixedFee.currency() == cap.currency());
        } else {
            require(percentage != null && fixedFee == null);
            require(percentage.value().signum() > 0);
        }
        require(exemptScholarshipIds != null);
        List<UUID> sorted = new ArrayList<>(new HashSet<>(exemptScholarshipIds));
        require(!sorted.contains(null) && sorted.size() <= MAX_EXEMPT_SCHOLARSHIPS);
        sorted.sort(Comparator.comparing(UUID::toString));
        exemptScholarshipIds = List.copyOf(sorted);
        require(inWindow(validFrom) && (validTo == null || (inWindow(validTo) && !validTo.isBefore(validFrom))));
        require((status == DunningRuleStatus.CLOSED) == (validTo != null));
        require((status == DunningRuleStatus.CLOSED) == (closedAt != null));
        require((activatedBy == null) == (activatedAt == null));
        require((discardedBy == null) == (discardedAt == null));
        switch (status) {
            case PENDING -> require(activatedBy == null && discardedBy == null && closedAt == null);
            case ACTIVE -> require(activatedBy != null && !activatedBy.equals(registeredBy) && discardedBy == null
                    && closedAt == null);
            case CLOSED -> require(activatedBy != null && !activatedBy.equals(registeredBy) && discardedBy == null);
            case DISCARDED -> require(discardedBy != null && activatedBy == null && closedAt == null);
        }
    }

    /** The currency of the rule: the one of its cap and, for a fixed fee, of its fee. */
    public CurrencyCode currency() {
        return cap.currency();
    }

    /**
     * Registers a rule: pending, at version zero. The texts are what the edge received; a malformed one is a value error.
     *
     * @param feeType the lowercase code of a {@link LateFeeType}
     * @param fixedFee the amount as a decimal string, for a fixed fee; {@code null} for a percentage
     * @param percentage the percentage points as a decimal string, for a percentage; {@code null} for a fixed fee
     * @param cap the amount as a decimal string
     * @param currency the ISO 4217 code
     * @param today the day of Honduras: a rule never starts in the past
     * @throws InvalidDunningRuleValueException when a value breaks a rule
     */
    public static DunningRule register(UUID id, int graceDays, String feeType, String fixedFee, String percentage,
            String cap, String currency, List<UUID> exemptScholarshipIds, LocalDate validFrom, UUID registeredBy,
            LocalDate today, Instant now) {
        Objects.requireNonNull(today, "today");
        require(validFrom != null && !validFrom.isBefore(today));
        try {
            CurrencyCode code = CurrencyCode.fromIsoCode(currency);
            return new DunningRule(id, graceDays, LateFeeType.parse(feeType),
                    fixedFee == null ? null : Money.of(fixedFee, code),
                    percentage == null ? null : Percentage.of(percentage), Money.of(Objects.requireNonNull(cap, "cap"), code),
                    exemptScholarshipIds == null ? List.of() : exemptScholarshipIds, validFrom, null,
                    DunningRuleStatus.PENDING, registeredBy, null, null, null, null, null, 0, now, now);
        } catch (DomainException e) {
            if (e instanceof InvalidDunningRuleValueException invalid) {
                throw invalid;
            }
            throw new InvalidDunningRuleValueException();
        }
    }

    /** A rule as the database holds it; the same checks as a new one. */
    public static DunningRule rehydrate(UUID id, int graceDays, LateFeeType feeType, Money fixedFee, Percentage percentage,
            Money cap, List<UUID> exemptScholarshipIds, LocalDate validFrom, LocalDate validTo, DunningRuleStatus status,
            UUID registeredBy, UUID activatedBy, Instant activatedAt, Instant closedAt, UUID discardedBy,
            Instant discardedAt, long version, Instant createdAt, Instant updatedAt) {
        return new DunningRule(id, graceDays, feeType, fixedFee, percentage, cap, exemptScholarshipIds, validFrom, validTo,
                status, registeredBy, activatedBy, activatedAt, closedAt, discardedBy, discardedAt, version, createdAt,
                updatedAt);
    }

    /**
     * Activates a pending rule. The checks run in this order: the status, the dual control, the start. The one in force, if any,
     * is closed by the caller with {@link #closedBefore}, which checks that this rule starts after it.
     *
     * @param actor who activates
     * @param today the day of Honduras, from {@link CollectionsCalendar#today}
     * @throws InvalidDunningRuleStateException when the rule is not pending
     * @throws DunningRuleSelfActivationException when the actor is the registrant
     * @throws DunningRuleStartPassedException when the rule starts before today
     */
    public DunningRule activate(UUID actor, LocalDate today, Instant now) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(today, "today");
        if (status != DunningRuleStatus.PENDING) {
            throw new InvalidDunningRuleStateException();
        }
        if (actor.equals(registeredBy)) {
            throw new DunningRuleSelfActivationException();
        }
        if (validFrom.isBefore(today)) {
            throw new DunningRuleStartPassedException();
        }
        return new DunningRule(id, graceDays, feeType, fixedFee, percentage, cap, exemptScholarshipIds, validFrom, null,
                DunningRuleStatus.ACTIVE, registeredBy, actor, now, null, null, null, version + 1, createdAt,
                lastChangeAt(now));
    }

    /**
     * Closes the active rule the day before {@code successor} starts, because the successor takes over.
     *
     * @throws InvalidDunningRuleStateException when this rule is not active
     * @throws DunningRuleStartNotAfterActiveException when the successor does not start after this rule did
     */
    public DunningRule closedBefore(DunningRule successor, Instant now) {
        Objects.requireNonNull(successor, "successor");
        if (status != DunningRuleStatus.ACTIVE) {
            throw new InvalidDunningRuleStateException();
        }
        if (!successor.validFrom.isAfter(validFrom)) {
            throw new DunningRuleStartNotAfterActiveException();
        }
        return new DunningRule(id, graceDays, feeType, fixedFee, percentage, cap, exemptScholarshipIds, validFrom,
                successor.validFrom.minusDays(1), DunningRuleStatus.CLOSED, registeredBy, activatedBy, activatedAt, now,
                null, null, version + 1, createdAt, lastChangeAt(now));
    }

    /**
     * Discards a pending rule that is not wanted; there is no way back.
     *
     * @throws InvalidDunningRuleStateException when the rule is not pending
     */
    public DunningRule discard(UUID actor, Instant now) {
        Objects.requireNonNull(actor, "actor");
        if (status != DunningRuleStatus.PENDING) {
            throw new InvalidDunningRuleStateException();
        }
        return new DunningRule(id, graceDays, feeType, fixedFee, percentage, cap, exemptScholarshipIds, validFrom, null,
                DunningRuleStatus.DISCARDED, registeredBy, null, null, null, actor, now, version + 1, createdAt,
                lastChangeAt(now));
    }

    /** Whether a simulation may run against the rule: the one in force, or one that is waiting for its activation. */
    public boolean simulable() {
        return status == DunningRuleStatus.ACTIVE || status == DunningRuleStatus.PENDING;
    }

    private Instant lastChangeAt(Instant now) {
        Objects.requireNonNull(now, "now");
        return now.isBefore(updatedAt) ? updatedAt : now;
    }

    private static boolean wholeCents(Money money) {
        return money.amount().stripTrailingZeros().scale() <= money.currency().minorUnitDigits();
    }

    private static boolean inWindow(LocalDate day) {
        return !day.isBefore(EARLIEST) && !day.isAfter(LATEST);
    }

    private static void require(boolean condition) {
        if (!condition) {
            throw new InvalidDunningRuleValueException();
        }
    }
}
