package com.confia.payments.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.util.List;

/** One page of the requests to transfer credit to a sibling. */
@Schema(name = "CreditTransferPage")
public record CreditTransferPageResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED) List<CreditTransferResponse> items,
        @Schema(requiredMode = RequiredMode.REQUIRED) long total,
        @Schema(requiredMode = RequiredMode.REQUIRED) int page,
        @Schema(requiredMode = RequiredMode.REQUIRED) int size) {
}
