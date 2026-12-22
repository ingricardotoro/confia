package com.confia.invoicing.web;

import com.confia.kernel.Money;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.math.RoundingMode;

/**
 * An amount of an invoice as it travels over the API, {@code { amount: string, currency: string }}: never a JSON number. The
 * amount is rounded by the server to the minor unit of the currency (two decimals for HNL and USD) with {@code HALF_UP}, and the
 * browser only formats it. The amounts of an issued invoice are already whole minor units, so the rounding changes nothing.
 */
@Schema(name = "InvoiceMoney", description = "A monetary amount as it travels over the API: never a JSON number")
public record InvoiceMoney(
        @Schema(requiredMode = RequiredMode.REQUIRED, pattern = "^\\d{1,10}(\\.\\d{1,2})?$",
                description = "Decimal amount in the minor unit of the currency, as a string") String amount,
        @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"HNL", "USD"},
                description = "ISO 4217 currency code") String currency) {

    static InvoiceMoney of(Money money) {
        if (money == null) {
            return null;
        }
        Money presented = money.roundToMinorUnit(RoundingMode.HALF_UP);
        return new InvoiceMoney(presented.amount().setScale(money.currency().minorUnitDigits()).toPlainString(),
                money.currency().name());
    }
}
