package com.confia.invoicing.domain;

import com.confia.kernel.CurrencyCode;
import com.confia.kernel.Money;
import com.confia.kernel.Percentage;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;
import java.util.UUID;

/**
 * One line of an invoice (docs/02-modelo-de-dominio.md, {@code FiscalDocumentLine}). The identity of every line is
 * {@code unitPrice x quantity - discountAmount + taxAmount = lineTotal}, and the line total is the amount the payment
 * applied to the charge, so the invoice totals add up to what was paid (INV-30).
 *
 * <p>PENDING VALIDATION WITH THE ACCOUNTANT (docs/cortes/invoicing-invoice-issuance.md, "Líneas"): the proration of a
 * charge paid in part. The tax and the discount of the line are the tax and the discount of the charge times the amount
 * applied over the total of the charge, rounded ONCE to the minor unit of the currency with {@code HALF_UP}, from the exact
 * quotient (never rounded to four decimals first). The unit price is what is left: the amount applied, less that tax, plus
 * that discount, so it is the price before discount and without tax.
 */
public record FiscalDocumentLine(UUID chargeId, int lineNumber, String description, int quantity, Money unitPrice,
        Money discountAmount, Percentage taxRatePercent, Money taxAmount, Money lineTotal) {

    /** Every line of this cut is one unit of one charge. */
    public static final int ONE_UNIT = 1;

    public FiscalDocumentLine {
        Objects.requireNonNull(chargeId, "chargeId");
        Objects.requireNonNull(description, "description");
        Objects.requireNonNull(unitPrice, "unitPrice");
        Objects.requireNonNull(discountAmount, "discountAmount");
        Objects.requireNonNull(taxAmount, "taxAmount");
        Objects.requireNonNull(lineTotal, "lineTotal");
        // An exempt line (no rate) carries no tax; discount and tax are never negative.
        if (lineNumber < 1 || quantity < 1 || !unitPrice.isPositive() || discountAmount.isNegative()
                || taxAmount.isNegative() || (taxRatePercent == null && !taxAmount.isZero())
                || unitPrice.multiply(quantity).subtract(discountAmount).add(taxAmount).compareTo(lineTotal) != 0) {
            throw new InvalidFiscalDocumentException();
        }
    }

    /**
     * Builds the line of a charge paid in whole or in part.
     *
     * @param lineNumber the position in the document, from one
     * @throws InvalidFiscalDocumentException when the line number is below one or the prorated price is not above zero
     */
    public static FiscalDocumentLine from(int lineNumber, InvoiceSourceLine source) {
        Objects.requireNonNull(source, "source");
        Money tax = prorate(source.chargeTax(), source);
        Money discount = prorate(source.chargeDiscount(), source);
        Money unitPrice = source.applied().subtract(tax).add(discount);
        return new FiscalDocumentLine(source.chargeId(), lineNumber, source.description(), ONE_UNIT, unitPrice,
                discount, source.taxRatePercent(), tax, source.applied());
    }

    /** {@code part x applied / total}, exact and then rounded once to the minor unit with {@code HALF_UP}. */
    private static Money prorate(Money part, InvoiceSourceLine source) {
        CurrencyCode currency = part.currency();
        BigDecimal exactProduct = part.amount().multiply(source.applied().amount());
        BigDecimal share = exactProduct.divide(source.chargeTotal().amount(), currency.minorUnitDigits(),
                RoundingMode.HALF_UP);
        return Money.of(share, currency);
    }
}
