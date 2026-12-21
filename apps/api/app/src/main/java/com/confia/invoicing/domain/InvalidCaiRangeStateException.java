package com.confia.invoicing.domain;

import com.confia.kernel.DomainException;

/**
 * The change asked for is not allowed from the status the range has (activate only from pending; suspend only from pending or active; there is no reactivation in this cut). Published to clients as the Problem Details code {@code invalid-cai-range-state}.
 */
public final class InvalidCaiRangeStateException extends DomainException {

    public static final String CODE = "invalid-cai-range-state";

    public InvalidCaiRangeStateException() {
        super(CODE, "the CAI range status does not allow that change");
    }
}
