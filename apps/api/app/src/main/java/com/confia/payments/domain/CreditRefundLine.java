package com.confia.payments.domain;

import com.confia.kernel.Money;
import java.util.Objects;
import java.util.UUID;

/** The part of one payment of the student that an approved refund reserves, and how much. */
public record CreditRefundLine(UUID paymentId, Money amount) {

    public CreditRefundLine {
        Objects.requireNonNull(paymentId, "paymentId");
        Objects.requireNonNull(amount, "amount");
        if (!amount.isPositive()) {
            throw new InvalidPaymentsValueException();
        }
    }
}
