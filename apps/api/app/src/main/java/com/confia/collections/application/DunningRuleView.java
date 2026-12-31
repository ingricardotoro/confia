package com.confia.collections.application;

import com.confia.collections.domain.DunningRule;
import com.confia.kernel.Money;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A late-fee rule as the web layer may see it: the enumerations are their lowercase texts, the percentage is text with four decimals
 * and the amounts are exact; the web layer rounds them for presentation. Each exempt scholarship carries its code.
 */
public record DunningRuleView(UUID id, int graceDays, String feeType, Money fixedFee, String percentage, Money cap,
        String currency, List<ExemptScholarshipView> exemptScholarships, LocalDate validFrom, LocalDate validTo,
        String status, UUID registeredBy, UUID activatedBy, Instant activatedAt, Instant closedAt, UUID discardedBy,
        Instant discardedAt, long version, Instant createdAt, Instant updatedAt) {

    public DunningRuleView {
        exemptScholarships = List.copyOf(exemptScholarships);
    }

    /** An exempt scholarship; the code is {@code null} only if the scholarship cannot be read any more. */
    public record ExemptScholarshipView(UUID id, String code) {
    }

    static DunningRuleView of(DunningRule rule, Map<UUID, String> codes) {
        return new DunningRuleView(rule.id(), rule.graceDays(), rule.feeType().code(), rule.fixedFee(),
                rule.percentage() == null ? null : rule.percentage().toPlainString(), rule.cap(),
                rule.currency().name(),
                rule.exemptScholarshipIds().stream().map(id -> new ExemptScholarshipView(id, codes.get(id))).toList(),
                rule.validFrom(), rule.validTo(), rule.status().code(), rule.registeredBy(), rule.activatedBy(),
                rule.activatedAt(), rule.closedAt(), rule.discardedBy(), rule.discardedAt(), rule.version(),
                rule.createdAt(), rule.updatedAt());
    }
}
