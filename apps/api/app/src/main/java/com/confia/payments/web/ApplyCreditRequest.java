package com.confia.payments.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.UUID;

/**
 * The body of {@code POST /api/v1/payments/credit-applications}: the student and the currency whose credit balance is applied. Each
 * request applies one currency. The institution is the one of the token, never a member of the body.
 */
public record ApplyCreditRequest(
        @Schema(requiredMode = RequiredMode.REQUIRED) @NotNull UUID studentId,
        @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"HNL", "USD"},
                description = "ISO 4217 code of the currency whose credit is applied")
        @NotNull @Pattern(regexp = "^(HNL|USD)$") String currency) {
}
