package com.confia.payments.domain;

import com.confia.kernel.DomainException;

/**
 * An allocation of the payment pays a charge of a sibling through an approved transfer, so the payment is not reversed: the credit
 * that paid that debt is not given back by reversing the payment. Published to clients as the Problem Details code {@code
 * credit-transferred}.
 */
public final class CreditTransferredException extends DomainException {

    public static final String CODE = "credit-transferred";

    public CreditTransferredException() {
        super(CODE, "the credit of the payment was transferred to a sibling and the payment is not reversed");
    }
}
