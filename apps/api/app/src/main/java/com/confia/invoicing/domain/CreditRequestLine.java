package com.confia.invoicing.domain;

import com.confia.kernel.Money;
import java.math.RoundingMode;
import java.util.Objects;
import java.util.UUID;

/**
 * What a person asks to credit of one line of an invoice: an amount above zero, a whole number of the minor unit, that is the
 * total to credit of the line (base, less discount, plus tax). The tax and the discount are not asked: they follow from the
 * original line.
 */
public record CreditRequestLine(UUID lineId, Money amount) {

    /** @throws InvalidFiscalDocumentException when the amount is not above zero or is not a whole number of cents */
    public CreditRequestLine {
        Objects.requireNonNull(lineId, "lineId");
        Objects.requireNonNull(amount, "amount");
        if (!amount.isPositive() || !amount.equals(amount.roundToMinorUnit(RoundingMode.HALF_UP))) {
            throw new InvalidFiscalDocumentException();
        }
    }
}
