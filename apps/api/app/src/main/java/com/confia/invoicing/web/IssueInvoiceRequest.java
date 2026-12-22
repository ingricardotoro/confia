package com.confia.invoicing.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.UUID;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * The body of {@code POST /api/v1/invoicing/invoices}: the payment to invoice and the establishment and emission point whose active
 * range numbers the invoice. The institution and the person who issues are the ones of the token and are never members of the body.
 * The alphabet and the length of the codes are provisional (PENDING VALIDATION WITH THE ACCOUNTANT, docs/04).
 */
public record IssueInvoiceRequest(
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The confirmed payment to invoice") @NotNull UUID paymentId,
        @Schema(requiredMode = RequiredMode.REQUIRED, maxLength = 10, pattern = "^[A-Za-z0-9]{1,10}$",
                description = "Establishment code of the range that numbers the invoice (provisional alphabet and length)")
        @NotBlank @Size(max = 10) @Pattern(regexp = "^[A-Za-z0-9]{1,10}$")
        @JsonDeserialize(using = StrictTextDeserializer.class) String establishmentCode,
        @Schema(requiredMode = RequiredMode.REQUIRED, maxLength = 10, pattern = "^[A-Za-z0-9]{1,10}$",
                description = "Emission point code of the range that numbers the invoice (provisional alphabet and length)")
        @NotBlank @Size(max = 10) @Pattern(regexp = "^[A-Za-z0-9]{1,10}$")
        @JsonDeserialize(using = StrictTextDeserializer.class) String emissionPointCode) {
}
