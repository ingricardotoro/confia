package com.confia.payments.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/**
 * The body of {@code POST /api/v1/payments/credit-transfers}: the student that gives credit, the sibling that receives it, the amount
 * (HNL, at most two decimals, greater than zero) and why, from 20 to 500 characters. The institution and the requester are the ones of
 * the token and are never members of the body. The reason may name a person: it lives only in the request and decision records and
 * never reaches a log through {@code toString}.
 */
public record CreditTransferRequestBody(
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The student whose credit balance gives the amount")
        @NotNull UUID fromStudentId,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The sibling whose open charges receive it")
        @NotNull UUID toStudentId,
        @Schema(requiredMode = RequiredMode.REQUIRED) @NotNull @Valid PaymentMoney amount,
        @Schema(requiredMode = RequiredMode.REQUIRED, minLength = 20, maxLength = 500)
        @NotNull @Size(min = 20, max = 500) @Pattern(regexp = "^[^\\p{Cc}\\p{Cf}]*$") String reason) {

    @Override
    public String toString() {
        return "CreditTransferRequestBody[fromStudentId=" + fromStudentId + ", toStudentId=" + toStudentId + "]";
    }
}
