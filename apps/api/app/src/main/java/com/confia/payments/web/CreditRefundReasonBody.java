package com.confia.payments.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * The body of {@code POST /api/v1/payments/credit-refunds/{id}/reject} and {@code .../cancel}: why, from 20 to 500 characters. The
 * reason may name a person: it lives only in the records of the refund and never reaches a log through {@code toString}.
 */
public record CreditRefundReasonBody(
        @Schema(requiredMode = RequiredMode.REQUIRED, minLength = 20, maxLength = 500)
        @NotNull @Size(min = 20, max = 500) @Pattern(regexp = "^[^\\p{Cc}\\p{Cf}]*$") String reason) {

    @Override
    public String toString() {
        return "CreditRefundReasonBody[reasonLength=" + (reason == null ? 0 : reason.length()) + "]";
    }
}
