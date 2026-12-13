package com.confia.payments.web;

import com.confia.charges.application.api.PayableCharges.ChargeLabel;
import com.confia.payments.application.CreditViews.LineView;
import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.LocalDate;
import java.util.UUID;

/**
 * One payment that pays one charge with part of the credit balance, as the API answers it: the amount, rounded by the server to the
 * minor unit, and the concept, period and due date of the charge so a screen can name it without another request.
 */
@Schema(name = "CreditLine")
public record CreditLineResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The payment whose remainder is applied") UUID paymentId,
        @Schema(requiredMode = RequiredMode.REQUIRED, description = "The charge that receives it") UUID chargeId,
        @Schema(requiredMode = RequiredMode.REQUIRED) PaymentMoney amount,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true) @JsonInclude(JsonInclude.Include.NON_NULL)
        String conceptCode,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true) @JsonInclude(JsonInclude.Include.NON_NULL)
        String conceptName,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true) @JsonInclude(JsonInclude.Include.NON_NULL)
        String periodLabel,
        @Schema(requiredMode = RequiredMode.NOT_REQUIRED, nullable = true) @JsonInclude(JsonInclude.Include.NON_NULL)
        LocalDate dueOn) {

    static CreditLineResponse of(LineView line) {
        ChargeLabel charge = line.charge();
        return new CreditLineResponse(line.paymentId(), line.chargeId(), PaymentMoney.of(line.amount()),
                charge == null ? null : charge.conceptCode(), charge == null ? null : charge.conceptName(),
                charge == null ? null : charge.periodLabel(), charge == null ? null : charge.dueOn());
    }
}
