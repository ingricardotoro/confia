package com.confia.collections.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import tools.jackson.databind.annotation.JsonDeserialize;

/** An amount in a request, {@code { amount: string, currency: string }}: whole cents, as text, never a JSON number. */
@Schema(name = "CollectionsMoneyRequest", description = "A monetary amount of a request: never a JSON number")
public record CollectionsMoneyRequest(
        @Schema(requiredMode = RequiredMode.REQUIRED, pattern = "^\\d{1,10}(\\.\\d{1,2})?$",
                description = "Decimal amount, at most two decimals, as a string")
        @NotBlank @Pattern(regexp = "^\\d{1,10}(\\.\\d{1,2})?$")
        @JsonDeserialize(using = StrictTextDeserializer.class) String amount,
        @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"HNL", "USD"}, description = "ISO 4217 currency code")
        @NotBlank @Pattern(regexp = "^(HNL|USD)$")
        @JsonDeserialize(using = StrictTextDeserializer.class) String currency) {
}
