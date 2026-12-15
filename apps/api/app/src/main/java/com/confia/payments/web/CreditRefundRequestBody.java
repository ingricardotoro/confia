package com.confia.payments.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/**
 * The body of {@code POST /api/v1/payments/credit-refunds}: the student whose credit is refunded, the guardian who receives the
 * money, how (cash or bank transfer), the amount (HNL, at most two decimals, greater than zero) and why, from 20 to 500 characters.
 * The institution and the requester are the ones of the token and are never members of the body. The reason may name a person: it
 * lives only in the request, rejection and cancellation records and never reaches a log through {@code toString}.
 */
public record CreditRefundRequestBody(
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The student whose credit balance is refunded")
        @NotNull UUID studentId,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The guardian who receives the money; needs a current link with the student")
        @NotNull UUID guardianId,
        @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"CASH", "BANK_TRANSFER"})
        @NotNull @Pattern(regexp = "CASH|BANK_TRANSFER") String method,
        @Schema(requiredMode = RequiredMode.REQUIRED) @NotNull @Valid PaymentMoney amount,
        @Schema(requiredMode = RequiredMode.REQUIRED, minLength = 20, maxLength = 500)
        @NotNull @Size(min = 20, max = 500) @Pattern(regexp = "^[^\\p{Cc}\\p{Cf}]*$") String reason) {

    @Override
    public String toString() {
        return "CreditRefundRequestBody[studentId=" + studentId + ", guardianId=" + guardianId + ", method=" + method + "]";
    }
}
