package com.confia.collections.application;

import com.confia.collections.domain.CollectionsCalendar;
import com.confia.collections.domain.DunningRule;
import com.confia.collections.domain.DunningRuleStatus;
import com.confia.collections.domain.InvalidDunningRuleValueException;
import com.confia.collections.domain.ResourceNotFoundException;
import com.confia.kernel.InstitutionId;
import com.confia.shared.audit.AuditLogWriter;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.TransactionRunner;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Registers, activates, discards, lists and reads the late-fee rules of the institution of the actor
 * (docs/cortes/collections-dunning-rules.md; INV-49 to INV-54 of docs/02-modelo-de-dominio.md rest on what this keeps true). The
 * institution is the one of the actor, never a member of a request. Nothing is deleted nor edited: a rule moves through its life
 * cycle and every move is audited in the same transaction.
 *
 * <p>Activating takes the rule in force and the pending one, in that order ({@code SELECT ... FOR UPDATE}), closes the first the day
 * before the second starts and activates the second, in one transaction, so there is no moment with two rules in force. When no rule is
 * in force there is nothing to lock, and the partial unique index is what lets only one of two concurrent activations win; the adapter
 * turns its violation into {@code dunning-rule-active-exists}. A configuration write takes no {@code Idempotency-Key} (the precedent
 * of the CAI ranges): it moves no money, and repeating it is refused by the status. "Today" is the day of Honduras.
 *
 * <p>Whoever holds {@code collections:configure} registers and discards; whoever holds {@code collections:approve} activates, and not
 * the registrant. A pending rule is discarded by the configuration side only: the approver who disagrees leaves it pending, which has
 * no effect (nothing is applied).
 */
public final class ManageDunningRules {

    /** The fields a list may be sorted by. */
    public static final Set<String> SORT_FIELDS = Set.of("validFrom", "createdAt");

    private final TransactionRunner transactionRunner;
    private final DunningRuleRepository rules;
    private final ScholarshipExemptionReader scholarships;
    private final AuditLogWriter auditLogWriter;
    private final Clock clock;

    public ManageDunningRules(TransactionRunner transactionRunner, DunningRuleRepository rules,
            ScholarshipExemptionReader scholarships, AuditLogWriter auditLogWriter, Clock clock) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.rules = Objects.requireNonNull(rules, "rules");
        this.scholarships = Objects.requireNonNull(scholarships, "scholarships");
        this.auditLogWriter = Objects.requireNonNull(auditLogWriter, "auditLogWriter");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /** An amount as the edge received it: the decimal text and the ISO 4217 code. */
    public record MoneyText(String amount, String currency) {

        public MoneyText {
            Objects.requireNonNull(amount, "amount");
            Objects.requireNonNull(currency, "currency");
        }
    }

    /**
     * Registers a rule, pending until another person activates it. The currency of the rule is the one of the cap, and a fixed fee in
     * another currency is refused.
     *
     * @param feeType the lowercase code of the type
     * @param fixedFee the fixed fee, or {@code null} for a percentage
     * @param percentage the percentage points as text, or {@code null} for a fixed fee
     */
    public DunningRuleView register(AuthenticatedActor actor, String requestId, int graceDays, String feeType,
            MoneyText fixedFee, String percentage, MoneyText cap, List<UUID> exemptScholarshipIds, LocalDate validFrom) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(cap, "cap");
        UUID auditRequestId = CollectionsAudit.requestId(Objects.requireNonNull(requestId, "requestId"));
        InstitutionId institution = new InstitutionId(actor.institutionId());
        Instant now = clock.instant();
        LocalDate today = CollectionsCalendar.today(clock);
        if (fixedFee != null && !fixedFee.currency().equals(cap.currency())) {
            throw new InvalidDunningRuleValueException();
        }
        return transactionRunner.execute(actor.securityContext(auditRequestId.toString()), () -> {
            DunningRule rule = DunningRule.register(UUID.randomUUID(), graceDays, feeType,
                    fixedFee == null ? null : fixedFee.amount(), percentage, cap.amount(), cap.currency(),
                    exemptScholarshipIds, validFrom, actor.accountId(), today, now);
            Map<UUID, String> codes = scholarships.codesOf(institution, rule.exemptScholarshipIds());
            if (!codes.keySet().containsAll(rule.exemptScholarshipIds())) {
                throw new InvalidDunningRuleValueException();
            }
            rules.insert(institution, rule);
            auditLogWriter.append(CollectionsAudit.registered(actor, auditRequestId, rule));
            return DunningRuleView.of(rule, codes);
        });
    }

    /**
     * Activates a pending rule as a person other than its registrant, and closes the one in force the day before the new one starts.
     */
    public DunningRuleView activate(AuthenticatedActor actor, String requestId, UUID id) {
        Objects.requireNonNull(actor, "actor");
        UUID auditRequestId = CollectionsAudit.requestId(Objects.requireNonNull(requestId, "requestId"));
        InstitutionId institution = new InstitutionId(actor.institutionId());
        Instant now = clock.instant();
        LocalDate today = CollectionsCalendar.today(clock);
        return transactionRunner.execute(actor.securityContext(auditRequestId.toString()), () -> {
            Optional<DunningRule> inForce = rules.lockActive(institution);
            DunningRule before = rules.lockById(institution, id).orElseThrow(ResourceNotFoundException::new);
            DunningRule after = before.activate(actor.accountId(), today, now);
            Optional<DunningRule> closed = inForce.map(current -> current.closedBefore(after, now));
            // The rule in force is closed first, so the partial unique index never sees two of them.
            if (closed.isPresent()) {
                rules.update(institution, closed.get());
                auditLogWriter.append(CollectionsAudit.closed(actor, auditRequestId, inForce.get(), closed.get()));
            }
            rules.update(institution, after);
            auditLogWriter.append(CollectionsAudit.activated(actor, auditRequestId, before, after,
                    closed.map(DunningRule::id).orElse(null)));
            return DunningRuleView.of(after, codesOf(institution, List.of(after)));
        });
    }

    /** Discards a pending rule that is not wanted. */
    public DunningRuleView discard(AuthenticatedActor actor, String requestId, UUID id) {
        Objects.requireNonNull(actor, "actor");
        UUID auditRequestId = CollectionsAudit.requestId(Objects.requireNonNull(requestId, "requestId"));
        InstitutionId institution = new InstitutionId(actor.institutionId());
        Instant now = clock.instant();
        return transactionRunner.execute(actor.securityContext(auditRequestId.toString()), () -> {
            DunningRule before = rules.lockById(institution, id).orElseThrow(ResourceNotFoundException::new);
            DunningRule after = before.discard(actor.accountId(), now);
            rules.update(institution, after);
            auditLogWriter.append(CollectionsAudit.discarded(actor, auditRequestId, before, after));
            return DunningRuleView.of(after, codesOf(institution, List.of(after)));
        });
    }

    /**
     * One page of the rules.
     *
     * @param status the status wanted (its lowercase code), or {@code null} for every one
     */
    public Page<DunningRuleView> list(AuthenticatedActor actor, String requestId, int page, int size, String sort,
            String status) {
        Objects.requireNonNull(actor, "actor");
        UUID auditRequestId = CollectionsAudit.requestId(Objects.requireNonNull(requestId, "requestId"));
        PageRequest request = PageRequest.of(page, size, sort, SORT_FIELDS, "validFrom", false);
        DunningRuleStatus wanted = status == null ? null : DunningRuleStatus.parse(status);
        InstitutionId institution = new InstitutionId(actor.institutionId());
        return transactionRunner.executeReadOnly(actor.securityContext(auditRequestId.toString()), () -> {
            Page<DunningRule> found = rules.list(institution, request, new DunningRuleFilter(wanted));
            Map<UUID, String> codes = codesOf(institution, found.items());
            return found.map(rule -> DunningRuleView.of(rule, codes));
        });
    }

    public DunningRuleView get(AuthenticatedActor actor, String requestId, UUID id) {
        Objects.requireNonNull(actor, "actor");
        UUID auditRequestId = CollectionsAudit.requestId(Objects.requireNonNull(requestId, "requestId"));
        InstitutionId institution = new InstitutionId(actor.institutionId());
        return transactionRunner.executeReadOnly(actor.securityContext(auditRequestId.toString()), () -> {
            DunningRule rule = rules.findById(institution, id).orElseThrow(ResourceNotFoundException::new);
            return DunningRuleView.of(rule, codesOf(institution, List.of(rule)));
        });
    }

    private Map<UUID, String> codesOf(InstitutionId institution, List<DunningRule> found) {
        Set<UUID> ids = new HashSet<>();
        found.forEach(rule -> ids.addAll(rule.exemptScholarshipIds()));
        return ids.isEmpty() ? Map.of() : scholarships.codesOf(institution, new ArrayList<>(ids));
    }
}
