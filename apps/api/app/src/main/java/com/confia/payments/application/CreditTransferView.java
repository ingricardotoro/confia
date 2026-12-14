package com.confia.payments.application;

import com.confia.kernel.Money;
import com.confia.payments.application.CreditViews.LineView;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * A request to transfer credit to a sibling as the web layer may see it: the codes of the two students, which the request does not
 * hold, the status DERIVED from the decision and the clock (never stored), the decision when there is one and, once approved, the
 * payment and charge pairs it paid. The request key and its hash stay inside. The amount is exact; the web layer rounds it for
 * presentation. The reasons may name a person: they never reach a log through {@code toString}.
 *
 * @param status {@code PENDING}, {@code APPROVED}, {@code REJECTED} or {@code EXPIRED}
 * @param decision {@code null} while nobody decided
 * @param lines the pairs an approval paid; empty until then
 */
public record CreditTransferView(UUID id, UUID fromStudentId, String fromStudentCode, UUID toStudentId, String toStudentCode,
        Money amount, String reason, UUID requestedBy, Instant requestedAt, Instant expiresAt, String status, Decision decision,
        List<LineView> lines) {

    public CreditTransferView {
        lines = List.copyOf(lines);
    }

    /**
     * What the decision left on the request: who, when, what, why (a rejection) and the CREDIT_TRANSFER transaction (an approval).
     *
     * @param kind {@code APPROVED} or {@code REJECTED}
     */
    public record Decision(String kind, UUID decidedBy, Instant decidedAt, String reason, UUID ledgerTransactionId) {
    }

    @Override
    public String toString() {
        return "CreditTransferView[id=" + id + ", status=" + status + "]";
    }
}
