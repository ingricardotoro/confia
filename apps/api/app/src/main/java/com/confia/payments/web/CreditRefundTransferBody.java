package com.confia.payments.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * The body of {@code POST /api/v1/payments/credit-refunds/{id}/deliver-transfer}: the bank the transfer was made from and its
 * reference. No account number is ever received or stored. The reference is a financial identifier: it never reaches a log whole.
 */
public record CreditRefundTransferBody(
        @Schema(requiredMode = RequiredMode.REQUIRED, minLength = 1, maxLength = 80)
        @NotNull @Size(min = 1, max = 80) @Pattern(regexp = "^[^\\p{Cc}\\p{Cf}]*$") String bankName,
        @Schema(requiredMode = RequiredMode.REQUIRED, minLength = 4, maxLength = 40)
        @NotNull @Size(min = 4, max = 40) @Pattern(regexp = "^[^\\p{Cc}\\p{Cf}]*$") String reference) {

    @Override
    public String toString() {
        return "CreditRefundTransferBody[bankName=" + bankName + "]";
    }
}
