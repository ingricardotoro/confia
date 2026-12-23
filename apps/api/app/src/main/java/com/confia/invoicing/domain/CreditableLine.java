package com.confia.invoicing.domain;

import com.confia.kernel.CurrencyMismatchException;
import com.confia.kernel.Money;
import java.util.Objects;
import java.util.UUID;

/**
 * A line of an issued invoice with what the credit notes already issued credited of it: the total, and the tax and the discount
 * inside that total. The remainders are what a new note may credit (INV-29); the invoice line itself never changes (INV-25).
 *
 * @param lineId the identifier of the line of the invoice
 * @param line the line as it was invoiced
 */
public record CreditableLine(UUID lineId, FiscalDocumentLine line, Money creditedTotal, Money creditedTax,
        Money creditedDiscount) {

    /**
     * @throws CurrencyMismatchException when an amount is not in the currency of the line
     * @throws InvalidFiscalDocumentException when an amount is negative or above the line, or the base credited is above its base
     */
    public CreditableLine {
        Objects.requireNonNull(lineId, "lineId");
        Objects.requireNonNull(line, "line");
        Objects.requireNonNull(creditedTotal, "creditedTotal");
        Objects.requireNonNull(creditedTax, "creditedTax");
        Objects.requireNonNull(creditedDiscount, "creditedDiscount");
        for (Money credited : new Money[] {creditedTotal, creditedTax, creditedDiscount}) {
            if (credited.currency() != line.lineTotal().currency()) {
                throw new CurrencyMismatchException(line.lineTotal().currency(), credited.currency());
            }
        }
        if (creditedTotal.isNegative() || creditedTax.isNegative() || creditedDiscount.isNegative()
                || creditedTotal.isGreaterThan(line.lineTotal()) || creditedTax.isGreaterThan(line.taxAmount())
                || creditedDiscount.isGreaterThan(line.discountAmount())
                || creditedTotal.subtract(creditedTax).add(creditedDiscount)
                        .isGreaterThan(line.unitPrice().multiply(line.quantity()))) {
            throw new InvalidFiscalDocumentException();
        }
    }

    /** The line of an invoice that no credit note touched. */
    public static CreditableLine untouched(UUID lineId, FiscalDocumentLine line) {
        Objects.requireNonNull(line, "line");
        Money zero = Money.zero(line.lineTotal().currency());
        return new CreditableLine(lineId, line, zero, zero, zero);
    }

    /** What is left to credit of the total of the line. */
    public Money remainingTotal() {
        return line.lineTotal().subtract(creditedTotal);
    }

    /** What is left of the tax of the line. */
    public Money remainingTax() {
        return line.taxAmount().subtract(creditedTax);
    }

    /** What is left of the discount of the line. */
    public Money remainingDiscount() {
        return line.discountAmount().subtract(creditedDiscount);
    }

    /** What is left of the price before discount and without tax: the total left, less the tax left, plus the discount left. */
    public Money remainingBase() {
        return remainingTotal().subtract(remainingTax()).add(remainingDiscount());
    }

    /**
     * The same line once a note credited {@code credited} of it.
     *
     * @throws InvalidFiscalDocumentException when that line of the note credits another line, or credits more than is left
     */
    public CreditableLine after(CreditNoteLine credited) {
        Objects.requireNonNull(credited, "credited");
        if (!lineId.equals(credited.originalLineId())) {
            throw new InvalidFiscalDocumentException();
        }
        return new CreditableLine(lineId, line, creditedTotal.add(credited.line().lineTotal()),
                creditedTax.add(credited.line().taxAmount()), creditedDiscount.add(credited.line().discountAmount()));
    }
}
