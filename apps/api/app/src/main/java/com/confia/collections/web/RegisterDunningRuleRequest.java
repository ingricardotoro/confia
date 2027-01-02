package com.confia.collections.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * The body of {@code POST /api/v1/collections/dunning-rules}: the terms of the late-fee rule. The institution and the registrant are
 * the ones of the token and are never members of the body; the status is the server's. A {@code fixed} rule carries {@code fixedFee}
 * and no {@code percentage}; a {@code percentage} rule carries {@code percentage} and no {@code fixedFee}. The currency of the rule is
 * the one of the {@code cap}, and a fixed fee in another currency is refused. A body that carries both or neither of {@code fixedFee} and
 * {@code percentage}, or the one that does not match the type, is refused by the domain ({@code validation-failed}).
 */
public record RegisterDunningRuleRequest(
        @Schema(requiredMode = RequiredMode.REQUIRED, minimum = "0", maximum = "365",
                description = "Calendar days after the due date in which no fee is charged; the fee starts the day after")
        @NotNull @Min(0) @Max(365)
        @JsonDeserialize(using = StrictWholeNumberDeserializer.class) Long graceDays,
        @Schema(requiredMode = RequiredMode.REQUIRED, allowableValues = {"fixed", "percentage"})
        @NotBlank @Pattern(regexp = "^(fixed|percentage)$")
        @JsonDeserialize(using = StrictTextDeserializer.class) String feeType,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true,
                description = "The fee of one overdue charge, for a fixed rule; whole cents, above zero")
        @Valid CollectionsMoneyRequest fixedFee,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true, pattern = "^\\d{1,3}(\\.\\d{1,4})?$",
                description = "Percentage points of what is pending on the charge, for a percentage rule; above 0 and at most 100, up to four decimals")
        @Pattern(regexp = "^\\d{1,3}(\\.\\d{1,4})?$")
        @JsonDeserialize(using = StrictTextDeserializer.class) String percentage,
        @Schema(requiredMode = RequiredMode.REQUIRED,
                description = "The most one charge pays in late fee; whole cents, above zero. Its currency is the one of the rule")
        @NotNull @Valid CollectionsMoneyRequest cap,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED,
                description = "Scholarships whose holders pay no late fee; at most 50, none repeated")
        @Size(max = 50) List<@NotNull UUID> exemptScholarshipIds,
        @Schema(requiredMode = RequiredMode.REQUIRED, format = "date",
                description = "First day of the rule, a day of Honduras: today or later, up to 2100-12-31")
        @NotNull LocalDate validFrom) {

}
