package com.confia.invoicing.domain;

import com.confia.kernel.CurrencyMismatchException;
import com.confia.kernel.Money;
import java.util.Objects;
import java.util.UUID;

/**
 * What the ledger transaction of a charge recorded when the charge accrued (docs/cortes/invoicing-credit-notes.md, "Libro mayor"): the
 * student whose receivable it debited and the accounts it used, with the gross revenue it credited, the benefit it debited and the
 * tax payable it credited. A credit note mirrors THESE accounts, never the posting map of the institution as it is now, so a map
 * changed after the charge cannot move the revenue to another account.
 *
 * <p>The benefit and the tax are absent (a {@code null} account and zero) when the charge had none: the ledger refuses an entry of
 * zero, so a posting of that kind never recorded them.
 *
 * @param revenue the gross price of the charge before discount and without tax, as credited to the revenue account
 * @param benefitsAccountId the account that received the discount, or {@code null} when the charge had none
 * @param taxAccountId the tax payable account, or {@code null} when the charge had no tax
 */
public record OriginalChargePosting(UUID chargeId, UUID studentId, UUID receivableAccountId, UUID revenueAccountId, Money revenue,
        UUID benefitsAccountId, Money benefits, UUID taxAccountId, Money tax) {

    /**
     * @throws NullPointerException when the charge, the student, the receivable or the revenue account is missing
     * @throws CurrencyMismatchException when the amounts are not in one currency
     * @throws InvalidFiscalDocumentException when an amount is negative, or an amount above zero names no account
     */
    public OriginalChargePosting {
        Objects.requireNonNull(chargeId, "chargeId");
        Objects.requireNonNull(studentId, "studentId");
        Objects.requireNonNull(receivableAccountId, "receivableAccountId");
        Objects.requireNonNull(revenueAccountId, "revenueAccountId");
        Objects.requireNonNull(revenue, "revenue");
        Objects.requireNonNull(benefits, "benefits");
        Objects.requireNonNull(tax, "tax");
        for (Money amount : new Money[] {benefits, tax}) {
            if (amount.currency() != revenue.currency()) {
                throw new CurrencyMismatchException(revenue.currency(), amount.currency());
            }
        }
        if (revenue.isNegative() || benefits.isNegative() || tax.isNegative()
                || (benefits.isPositive() && benefitsAccountId == null) || (tax.isPositive() && taxAccountId == null)) {
            throw new InvalidFiscalDocumentException();
        }
    }
}
