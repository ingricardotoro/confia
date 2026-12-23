package com.confia.invoicing.domain;

import com.confia.kernel.CurrencyCode;
import com.confia.kernel.CurrencyMismatchException;
import com.confia.kernel.Money;
import java.util.Objects;

/**
 * What the credit notes already issued credited of one charge, whatever invoice they belong to: the base (price before discount and
 * without tax), the discount and the tax. It is what the posting of the charge has already given back (the cap of
 * {@link CreditNoteLedgerPlan}).
 */
public record PreviouslyCredited(Money base, Money discount, Money tax) {

    /** @throws InvalidFiscalDocumentException when an amount is negative; {@link CurrencyMismatchException} when the currencies differ */
    public PreviouslyCredited {
        Objects.requireNonNull(base, "base");
        Objects.requireNonNull(discount, "discount");
        Objects.requireNonNull(tax, "tax");
        for (Money amount : new Money[] {discount, tax}) {
            if (amount.currency() != base.currency()) {
                throw new CurrencyMismatchException(base.currency(), amount.currency());
            }
        }
        if (base.isNegative() || discount.isNegative() || tax.isNegative()) {
            throw new InvalidFiscalDocumentException();
        }
    }

    /** A charge that no credit note touched. */
    public static PreviouslyCredited none(CurrencyCode currency) {
        Money zero = Money.zero(currency);
        return new PreviouslyCredited(zero, zero, zero);
    }
}
