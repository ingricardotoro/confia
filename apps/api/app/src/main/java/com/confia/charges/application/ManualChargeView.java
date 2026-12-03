package com.confia.charges.application;

import com.confia.kernel.Money;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * A request for a manual charge as the web layer may see it: the student code and the code and name of the concept, which the
 * request does not hold, the three amounts the server computed, the status DERIVED from the decision and the clock (never stored), and
 * the decision when there is one. The request key and its hash stay inside. The amounts are exact; the web layer rounds them for
 * presentation. The reason may name a person: it never reaches a log through {@code toString}.
 *
 * @param taxRatePercent the percentage the tax was computed with, in percentage points, or {@code null} when the concept is not taxable
 * @param status {@code PENDING}, {@code APPROVED}, {@code REJECTED} or {@code EXPIRED}
 * @param expiresAt the instant after which a request nobody decided is expired
 * @param decision {@code null} while nobody decided
 */
public record ManualChargeView(UUID id, UUID studentId, String studentCode, UUID paymentConceptId, String conceptCode,
        String conceptName, String conceptCategory, String periodLabel, LocalDate periodStart, LocalDate periodEnd,
        LocalDate dueOn, Money base, Money tax, Money total, String taxRatePercent, String reason, UUID requestedBy,
        Instant requestedAt, Instant expiresAt, String status, Decision decision) {

    /**
     * What the decision left on the request: who, when, what, why (a rejection) and the manual charge (an approval).
     *
     * @param kind {@code APPROVED} or {@code REJECTED}
     */
    public record Decision(String kind, UUID decidedBy, Instant decidedAt, String reason, UUID chargeId) {
    }

    @Override
    public String toString() {
        return "ManualChargeView[id=" + id + ", status=" + status + "]";
    }
}
