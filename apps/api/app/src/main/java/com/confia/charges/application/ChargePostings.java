package com.confia.charges.application;

import com.confia.charges.domain.ChargeAmounts;
import com.confia.charges.domain.PostingAccountMap;
import com.confia.kernel.Money;
import com.confia.ledger.application.api.LedgerPostingApi;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The ledger transaction of a charge, one shape for every origin: the accrual of a plan and the approval of a manual charge post
 * the same entries, so the receivable, the revenue and the tax payable of a charge never depend on who produced it.
 *
 * <p>Debit the receivable of the student for the total (the net base plus the tax), credit the revenue of the category for the
 * GROSS base, debit the benefits account for the benefit and, when there is tax, credit the tax payable. It balances because the total
 * is the base minus the benefit plus the tax, so the debits (total plus benefit) are the credits (base plus tax). Nothing is posted
 * to the receivable when the benefit takes the whole base, because the ledger refuses an entry of zero. A manual charge has no
 * benefit.
 */
final class ChargePostings {

    static final String SOURCE_MODULE = "charges";

    private ChargePostings() {
    }

    /**
     * @param effectiveOn the date of the transaction
     * @param chargeId the charge the transaction belongs to: the source reference the database checks
     * @param idempotencyKey the permanent key of the posting
     * @throws IllegalStateException when the map lacks an account the charge needs; the callers check the map first
     */
    static LedgerPostingApi.ChargePosting of(PostingAccountMap map, UUID studentId, String conceptCategory,
            ChargeAmounts amounts, LocalDate effectiveOn, UUID chargeId, String idempotencyKey) {
        Money base = amounts.base();
        Money tax = amounts.tax();
        Money benefit = amounts.discount();
        UUID receivable = map.receivable().orElseThrow(() -> new IllegalStateException("no receivable account"));
        UUID revenue = map.revenueFor(conceptCategory)
                .orElseThrow(() -> new IllegalStateException("no revenue account for the category"));
        List<LedgerPostingApi.Line> lines = new ArrayList<>();
        if (amounts.total().isPositive()) {
            lines.add(new LedgerPostingApi.Line(receivable, studentId, LedgerPostingApi.Side.DEBIT, amounts.total()));
        }
        lines.add(new LedgerPostingApi.Line(revenue, null, LedgerPostingApi.Side.CREDIT, base));
        if (benefit.isPositive()) {
            UUID benefits = map.benefits().orElseThrow(() -> new IllegalStateException("no benefits account"));
            lines.add(new LedgerPostingApi.Line(benefits, null, LedgerPostingApi.Side.DEBIT, benefit));
        }
        if (tax.isPositive()) {
            UUID taxPayable = map.taxPayable().orElseThrow(() -> new IllegalStateException("no tax payable account"));
            lines.add(new LedgerPostingApi.Line(taxPayable, null, LedgerPostingApi.Side.CREDIT, tax));
        }
        return new LedgerPostingApi.ChargePosting(effectiveOn, SOURCE_MODULE, chargeId, idempotencyKey, lines);
    }
}
