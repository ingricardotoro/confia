package com.confia.payments.domain;

import com.confia.kernel.Money;
import java.util.Objects;
import java.util.UUID;

/** The allocation an approved transfer created: the payment of the source student that pays a charge of the sibling, and how much. */
public record CreditTransferLine(UUID allocationId, UUID paymentId, UUID chargeId, Money amount) {

    public CreditTransferLine {
        Objects.requireNonNull(allocationId, "allocationId");
        Objects.requireNonNull(paymentId, "paymentId");
        Objects.requireNonNull(chargeId, "chargeId");
        Objects.requireNonNull(amount, "amount");
        if (!amount.isPositive()) {
            throw new InvalidPaymentsValueException();
        }
    }
}
