package com.confia.cashbox.web;

import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.media.Schema.RequiredMode;
import java.time.Instant;
import java.util.UUID;

/** One movement of cash. The key of its request never leaves the server; the notes may name a person. */
public record MovementResponse(
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID id,
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID sessionId,
        @Schema(requiredMode = RequiredMode.REQUIRED,
                allowableValues = {"deposit", "withdrawal", "adjustment", "payment_in", "payment_out", "refund_out"},
                description = "payment_in is the cash left by a cash payment (docs/cortes/payments-register.md); payment_out is "
                        + "the cash taken out by the reversal of a cash payment (docs/cortes/payments-reversal.md); refund_out "
                        + "is the cash a cashier hands over when a refund of credit is delivered "
                        + "(docs/cortes/payments-credit-refund.md)")
        String type,
        @Schema(requiredMode = RequiredMode.REQUIRED) CashMoney amount,
        String notes,
        @Schema(requiredMode = RequiredMode.REQUIRED) UUID createdBy,
        @Schema(requiredMode = RequiredMode.REQUIRED) Instant createdAt) {

    @Override
    public String toString() {
        return "MovementResponse[id=" + id + ", sessionId=" + sessionId + ", type=" + type + "]";
    }
}
