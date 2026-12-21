package com.confia.invoicing.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.annotation.JsonDeserialize;

/** The body of {@code POST /api/v1/invoicing/cai-ranges/{id}/suspension}: why the range is suspended. */
public record SuspendCaiRangeRequest(
        @Schema(requiredMode = RequiredMode.REQUIRED, maxLength = 500,
                description = "Why the range is suspended; recorded in the range and in the audit trail. Never put a personal datum in it")
        @NotBlank @Size(max = 500) @Pattern(regexp = "^[^\\p{Cc}\\p{Cf}]*$")
        @JsonDeserialize(using = StrictTextDeserializer.class) String reason) {
}
