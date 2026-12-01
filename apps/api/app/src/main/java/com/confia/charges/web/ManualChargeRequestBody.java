package com.confia.charges.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.UUID;

/**
 * The body of {@code POST /api/v1/charges/manual-charge-requests}: the owner decided what is captured (concept, month, base amount, due
 * date) and why. The tax and the total are computed by the server and are not members of the body; neither is the institution, which
 * is the one of the token. The reason may name a person: it never reaches a log through {@code toString}.
 */
public record ManualChargeRequestBody(
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "A student enrolled in the institution") @NotNull UUID studentId,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "An active payment concept of the catalog")
        @NotNull UUID paymentConceptId,
        @Schema(requiredMode = RequiredMode.REQUIRED, format = "date", description = "First day of the month the charge is for")
        @NotNull @PeriodStartDay LocalDate periodStart,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The base amount, before tax") @NotNull @Valid
        ManualChargeAmountBody amount,
        @Schema(requiredMode = RequiredMode.REQUIRED, format = "date",
                description = "From the first day of the month to 28 days after its last day")
        @NotNull LocalDate dueOn,
        @Schema(requiredMode = RequiredMode.REQUIRED, minLength = 20, maxLength = 500,
                description = "Why the charge is requested, from 20 to 500 characters")
        @NotBlank @Size(min = 20, max = 500) @Pattern(regexp = "^[^\\p{Cc}\\p{Cf}]*$") String reason) {

    @Override
    public String toString() {
        return "ManualChargeRequestBody[studentId=" + studentId + ", paymentConceptId=" + paymentConceptId + "]";
    }
}
