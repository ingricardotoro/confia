package com.confia.charges.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * The base amount of a manual charge as it comes in, {@code { amount: string, currency: string }}: never a JSON number. The amount has at
 * most two decimals, the minor unit of both currencies, and is not negative; the domain checks it again and refuses zero.
 */
@Schema(name = "ManualChargeAmountBody", description = "A monetary amount as it travels over the API: never a JSON number")
public record ManualChargeAmountBody(
        @Schema(requiredMode = RequiredMode.REQUIRED, pattern = "^\\d{1,10}(\\.\\d{1,2})?$",
                description = "Decimal amount in the minor unit of the currency, as a string; greater than zero")
        @NotNull @Pattern(regexp = "^\\d{1,10}(\\.\\d{1,2})?$") String amount,
        @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"HNL", "USD"}, description = "ISO 4217 currency code")
        @NotNull @Pattern(regexp = "^(HNL|USD)$") String currency) {
}
