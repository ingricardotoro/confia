package com.confia.students.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import jakarta.validation.constraints.Size;

/**
 * The body of {@code PUT /api/v1/enrollments/{id}/booklet-number}: the number of the paper payment booklet of
 * the enrollment (docs/cortes/enrollments-booklet-number.md). {@code null} or blank removes it.
 */
public record ChangeBookletNumberRequest(
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true, maxLength = 30,
                description = "Stripped: 1 to 30 characters, a letter or a digit first, then letters, digits, spaces, "
                        + "hyphens and slashes; null or blank removes the number")
        @Size(max = 60) String bookletNumber) {
}
