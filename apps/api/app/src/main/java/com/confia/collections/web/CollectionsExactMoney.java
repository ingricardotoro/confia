package com.confia.collections.web;

import com.confia.kernel.Money;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;

/**
 * The fee of a line before the cap, with the four decimals the calculation works in (S3), so a person can follow the line: {@code {
 * amount: string, currency: string }}, never a JSON number. It is a step of the explanation and not an amount that is charged: the fee
 * that would be charged is the {@link CollectionsMoney} of the line, rounded once to cents.
 */
@Schema(name = "CollectionsExactMoney", description = "An intermediate amount of the calculation with four decimals: never a JSON number")
public record CollectionsExactMoney(
        @Schema(requiredMode = RequiredMode.REQUIRED, pattern = "^\\d{1,10}\\.\\d{4}$",
                description = "Decimal amount with four decimals, as a string") String amount,
        @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"HNL", "USD"},
                description = "ISO 4217 currency code") String currency) {

    static CollectionsExactMoney of(Money money) {
        if (money == null) {
            return null;
        }
        return new CollectionsExactMoney(money.amount().setScale(Money.SCALE).toPlainString(), money.currency().name());
    }
}
