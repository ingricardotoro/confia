package com.confia.invoicing.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * The body of {@code POST /api/v1/invoicing/cai-ranges}: what the SAR authorized. The institution and the registrant are
 * the ones of the token and are never members of the body; the status and the current number are the server's. The
 * alphabet and the lengths of the CAI and of the codes are provisional (PENDING VALIDATION WITH THE ACCOUNTANT, docs/04).
 */
public record RegisterCaiRangeRequest(
        @Schema(requiredMode = RequiredMode.REQUIRED, maxLength = 50, pattern = "^[A-Za-z0-9-]{1,50}$",
                description = "The CAI as the SAR issued it: letters, digits and hyphen (provisional alphabet and length)")
        @NotBlank @Size(max = 50) @Pattern(regexp = "^[A-Za-z0-9-]{1,50}$")
        @JsonDeserialize(using = StrictTextDeserializer.class) String cai,
        @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"invoice", "credit_note", "debit_note", "receipt"})
        @NotBlank @Pattern(regexp = "^(invoice|credit_note|debit_note|receipt)$")
        @JsonDeserialize(using = StrictTextDeserializer.class) String documentType,
        @Schema(requiredMode = RequiredMode.REQUIRED, maxLength = 10, pattern = "^[A-Za-z0-9]{1,10}$",
                description = "Establishment code (provisional alphabet and length)")
        @NotBlank @Size(max = 10) @Pattern(regexp = "^[A-Za-z0-9]{1,10}$")
        @JsonDeserialize(using = StrictTextDeserializer.class) String establishmentCode,
        @Schema(requiredMode = RequiredMode.REQUIRED, maxLength = 10, pattern = "^[A-Za-z0-9]{1,10}$",
                description = "Emission point code (provisional alphabet and length)")
        @NotBlank @Size(max = 10) @Pattern(regexp = "^[A-Za-z0-9]{1,10}$")
        @JsonDeserialize(using = StrictTextDeserializer.class) String emissionPointCode,
        @Schema(requiredMode = RequiredMode.REQUIRED, minimum = "1", maximum = "9007199254740991",
                description = "First authorized number")
        @NotNull @Min(1) @Max(9_007_199_254_740_991L)
        @JsonDeserialize(using = StrictWholeNumberDeserializer.class) Long rangeFrom,
        @Schema(requiredMode = RequiredMode.REQUIRED, minimum = "1", maximum = "9007199254740991",
                description = "Last authorized number, not before rangeFrom")
        @NotNull @Min(1) @Max(9_007_199_254_740_991L)
        @JsonDeserialize(using = StrictWholeNumberDeserializer.class) Long rangeTo,
        @Schema(requiredMode = RequiredMode.REQUIRED, format = "date",
                description = "Day the SAR authorized the range, from 2000-01-01 to 2100-12-31")
        @NotNull LocalDate authorizedOn,
        @Schema(requiredMode = RequiredMode.REQUIRED, format = "date",
                description = "Last day documents may be issued, after authorizedOn, up to 2100-12-31")
        @NotNull LocalDate issuanceDeadline) {
}
