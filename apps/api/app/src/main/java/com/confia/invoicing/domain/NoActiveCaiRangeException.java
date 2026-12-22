package com.confia.invoicing.domain;

import com.confia.kernel.DomainException;

/**
 * There is no active invoice range for the establishment and the emission point asked for, and none that ran out: the invoice is not issued (INV-27, docs/04 section 4.5). Published to clients as the Problem Details code {@code no-active-cai-range}.
 */
public final class NoActiveCaiRangeException extends DomainException {

    public static final String CODE = "no-active-cai-range";

    public NoActiveCaiRangeException() {
        super(CODE, "there is no active CAI range for that establishment and emission point");
    }
}
