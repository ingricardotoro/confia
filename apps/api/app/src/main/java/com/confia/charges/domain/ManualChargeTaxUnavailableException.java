package com.confia.charges.domain;

import com.confia.kernel.DomainException;

/**
 * The concept is taxable but its tax rate cannot be applied to the period of the manual charge (missing, inactive or not in force). Published to clients as the Problem Details code {@code manual-charge-tax-unavailable}.
 */
public final class ManualChargeTaxUnavailableException extends DomainException {

    public static final String CODE = "manual-charge-tax-unavailable";

    public ManualChargeTaxUnavailableException() {
        super(CODE, "the tax rate of the concept cannot be applied to the period");
    }
}
