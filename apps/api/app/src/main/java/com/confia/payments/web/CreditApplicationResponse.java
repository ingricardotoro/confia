package com.confia.payments.web;

import com.confia.payments.application.CreditViews.CreditApplicationView;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * An application of the credit balance of a student, as the API answers it: who applied it, when, the total (rounded by the server to
 * the minor unit) and the payment and charge pairs it created.
 */
@Schema(name = "CreditApplication")
public record CreditApplicationResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID studentId,
        @Schema(requiredMode = RequiredMode.REQUIRED) PaymentMoney amount,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The staff account that applied the credit") UUID appliedBy,
        @Schema(requiredMode = RequiredMode.REQUIRED) Instant appliedAt,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The payment and charge pairs, in the order they were applied")
        List<CreditLineResponse> lines) {

    static CreditApplicationResponse of(CreditApplicationView view) {
        return new CreditApplicationResponse(view.id(), view.studentId(), PaymentMoney.of(view.amount()), view.appliedBy(),
                view.appliedAt(), view.lines().stream().map(CreditLineResponse::of).toList());
    }
}
