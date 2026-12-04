package com.confia.charges.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** The body of {@code POST /api/v1/charges/manual-charge-requests/{id}/reject}: why the request is rejected. */
public record ManualChargeRejectBody(
        @Schema(requiredMode = RequiredMode.REQUIRED, minLength = 20, maxLength = 500,
                description = "Why the request is rejected, from 20 to 500 characters")
        @NotBlank @Size(min = 20, max = 500) @Pattern(regexp = "^[^\\p{Cc}\\p{Cf}]*$") String reason) {

    /** The reason is free text that may name a person: it never reaches a log through this method. */
    @Override
    public String toString() {
        return "ManualChargeRejectBody[reasonLength=" + (reason == null ? 0 : reason.length()) + "]";
    }
}
