package com.confia.invoicing.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * An amount a person asks to credit, {@code { amount: string, currency: string }}: never a JSON number. At most two decimals, in the
 * currency of the invoice; the domain checks that it is above zero, a whole number of cents, in the currency of the invoice and not more
 * than what is left of the line.
 */
@Schema(name = "CreditNoteMoneyRequest", description = "An amount to credit as it travels over the API: never a JSON number")
public record CreditNoteMoneyRequest(
        @Schema(requiredMode = RequiredMode.REQUIRED, pattern = "^\\d{1,10}(\\.\\d{1,2})?$",
                description = "Decimal amount in the minor unit of the currency, as a string")
        @NotNull @Pattern(regexp = "^\\d{1,10}(\\.\\d{1,2})?$") @JsonDeserialize(using = StrictTextDeserializer.class) String amount,
        @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"HNL", "USD"}, description = "ISO 4217 currency code of the invoice")
        @NotNull @Pattern(regexp = "^(HNL|USD)$") @JsonDeserialize(using = StrictTextDeserializer.class) String currency) {
}
