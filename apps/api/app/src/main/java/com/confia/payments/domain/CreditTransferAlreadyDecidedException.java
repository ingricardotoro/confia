package com.confia.payments.domain;

import com.confia.kernel.DomainException;

/** The request to transfer credit was already approved or rejected. Published to clients as the Problem Details code {@code credit-transfer-already-decided}. */
public final class CreditTransferAlreadyDecidedException extends DomainException {

    public static final String CODE = "credit-transfer-already-decided";

    public CreditTransferAlreadyDecidedException() {
        super(CODE, "the credit transfer request was already decided");
    }
}
