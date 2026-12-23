package com.confia.invoicing.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.util.List;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * The body of {@code POST /api/v1/invoicing/invoices/{id}/credit-notes}: what to credit of each line of the invoice, why, and the words
 * of the person when the reason asks for them. The invoice is the one of the path; the institution and the person who issues are those
 * of the token and are never members of the body. The catalog of reasons is PROVISIONAL (PENDING VALIDATION WITH THE ACCOUNTANT,
 * risk R02). The free text may name a person: it lives only in the credit note and never reaches a log or the audit trail.
 */
public record IssueCreditNoteRequest(
        @Schema(requiredMode = RequiredMode.REQUIRED,
                description = "The lines to credit: each a line of the invoice, once, with the total to credit of it")
        @NotEmpty @Size(min = 1, max = 100) List<@NotNull @Valid Line> lines,
        @Schema(requiredMode = RequiredMode.REQUIRED,
                allowableValues = {"amount_error", "concept_error", "later_scholarship_or_discount", "payment_refund", "other"},
                description = "The reason, from the provisional catalog")
        @NotNull @Pattern(regexp = "^(amount_error|concept_error|later_scholarship_or_discount|payment_refund|other)$")
        @JsonDeserialize(using = StrictTextDeserializer.class) String reason,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true, maxLength = 500,
                description = "The words of the person; required when the reason is other")
        @Size(max = 500) @Pattern(regexp = "^[^\\p{Cc}\\p{Cf}]*$")
        @JsonDeserialize(using = StrictTextDeserializer.class) String reasonText) {

    /**
     * The line of the invoice (its position, from 1) and the total to credit of it. Its schema carries an explicit name: springdoc
     * names schemas by the simple class name, and without it this record collapses into the accrual simulation's {@code Line}.
     */
    @Schema(name = "IssueCreditNoteLine", description = "A line of the invoice to credit and the total to credit of it")
    public record Line(
            @Schema(requiredMode = RequiredMode.REQUIRED, minimum = "1", description = "Position of the line in the invoice, from 1")
            @NotNull @Min(1) @Max(1000) @JsonDeserialize(using = StrictWholeNumberDeserializer.class) Long lineNumber,
            @Schema(requiredMode = RequiredMode.REQUIRED) @NotNull @Valid CreditNoteMoneyRequest amount) {
    }

    @Override
    public String toString() {
        return "IssueCreditNoteRequest[lines=" + lines.size() + ", reason=" + reason + "]";
    }
}
