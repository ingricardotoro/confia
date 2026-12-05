package com.confia.charges.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/**
 * The body of {@code POST /api/v1/charges/adjustment-requests}: the charge, how much to take off what is owed on it and why. The
 * institution is the one of the token and the student is the one of the charge: neither is a member of the body. The reason may name a
 * person: it never reaches a log through {@code toString}.
 */
public record AdjustmentRequestBody(
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "An active charge of the institution") @NotNull UUID chargeId,
        @Schema(requiredMode = RequiredMode.REQUIRED,
                description = "How much is taken off what is owed on the charge: above zero, in its currency, up to what is outstanding")
        @NotNull @Valid ManualChargeAmountBody amount,
        @Schema(requiredMode = RequiredMode.REQUIRED, minLength = 20, maxLength = 500,
                description = "Why the adjustment is requested, from 20 to 500 characters")
        @NotBlank @Size(min = 20, max = 500) @Pattern(regexp = "^[^\\p{Cc}\\p{Cf}]*$") String reason) {

    @Override
    public String toString() {
        return "AdjustmentRequestBody[chargeId=" + chargeId + "]";
    }
}
