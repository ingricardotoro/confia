package com.confia.invoicing.domain;

import com.confia.kernel.CurrencyMismatchException;
import com.confia.kernel.Money;
import com.confia.kernel.Percentage;
import java.math.RoundingMode;
import java.util.Objects;
import java.util.UUID;

/**
 * What an invoice line is built from: a charge that a confirmed payment applied to, as the payment and the charge hold it.
 * Every amount is a positive or zero multiple of the minor unit of one currency; the charge total is what the charge asked
 * (its base, less its discount, plus its tax) and the amount applied is the part of it that this payment paid.
 *
 * @param description the concept and its period, stripped, at most {@value #MAX_DESCRIPTION} characters
 * @param applied the amount of the payment applied to the charge, above zero and at most {@code chargeTotal}
 * @param chargeTotal the total of the charge, above zero
 * @param chargeDiscount the discount of the whole charge
 * @param chargeTax the tax of the whole charge, zero for an exempt charge
 * @param taxRatePercent the rate the charge was taxed at, or {@code null} for an exempt charge
 */
public record InvoiceSourceLine(UUID chargeId, String description, Money applied, Money chargeTotal,
        Money chargeDiscount, Money chargeTax, Percentage taxRatePercent) {

    public static final int MAX_DESCRIPTION = 300;

    public InvoiceSourceLine {
        Objects.requireNonNull(chargeId, "chargeId");
        Objects.requireNonNull(applied, "applied");
        Objects.requireNonNull(chargeTotal, "chargeTotal");
        Objects.requireNonNull(chargeDiscount, "chargeDiscount");
        Objects.requireNonNull(chargeTax, "chargeTax");
        description = FiscalText.clean(description, MAX_DESCRIPTION);
        for (Money other : new Money[] {chargeTotal, chargeDiscount, chargeTax}) {
            if (other.currency() != applied.currency()) {
                throw new CurrencyMismatchException(applied.currency(), other.currency());
            }
        }
        boolean wholeUnits = isMinorUnitMultiple(applied) && isMinorUnitMultiple(chargeTotal)
                && isMinorUnitMultiple(chargeDiscount) && isMinorUnitMultiple(chargeTax);
        boolean amountsFit = applied.isPositive() && chargeTotal.isPositive() && applied.isLessThanOrEqual(chargeTotal)
                && !chargeDiscount.isNegative() && !chargeTax.isNegative();
        // An exempt charge carries no tax; a taxable one has a rate above zero.
        boolean taxFits = taxRatePercent == null ? chargeTax.isZero() : taxRatePercent.value().signum() > 0;
        if (!wholeUnits || !amountsFit || !taxFits) {
            throw new InvalidFiscalDocumentException();
        }
    }

    private static boolean isMinorUnitMultiple(Money amount) {
        return amount.equals(amount.roundToMinorUnit(RoundingMode.HALF_UP));
    }
}
