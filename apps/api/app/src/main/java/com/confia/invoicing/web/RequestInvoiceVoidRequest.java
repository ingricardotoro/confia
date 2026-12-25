package com.confia.invoicing.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.annotation.JsonDeserialize;

/**
 * The body of {@code POST /api/v1/invoicing/invoices/{id}/void-requests}: why the invoice is voided, as a code of the provisional catalog
 * and the words of the person. The invoice is the one of the path; the institution and the person who asks are those of the token and
 * are never members of the body. The catalog of reasons is PROVISIONAL (PENDING VALIDATION WITH THE ACCOUNTANT, risk R02). The text may
 * name a person: it lives only in the void request and never reaches a log or the audit trail (which carries the code).
 */
public record RequestInvoiceVoidRequest(
        @Schema(requiredMode = RequiredMode.REQUIRED,
                allowableValues = {"receiver_data_error", "payment_registered_in_error", "issued_in_error", "other"},
                description = "The reason, from the provisional catalog")
        @NotNull @Pattern(regexp = "^(receiver_data_error|payment_registered_in_error|issued_in_error|other)$")
        @JsonDeserialize(using = StrictTextDeserializer.class) String reason,
        @Schema(requiredMode = RequiredMode.REQUIRED, minLength = 20, maxLength = 500,
                description = "The words of the person, from 20 to 500 characters once stripped; no control characters")
        @NotNull @Size(min = 20, max = 500) @Pattern(regexp = "^[^\\p{Cc}\\p{Cf}]*$")
        @JsonDeserialize(using = StrictTextDeserializer.class) String reasonText) {

    @Override
    public String toString() {
        return "RequestInvoiceVoidRequest[reason=" + reason + "]";
    }
}
