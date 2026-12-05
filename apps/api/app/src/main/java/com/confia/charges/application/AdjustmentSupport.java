package com.confia.charges.application;

import com.confia.charges.application.api.ChargePayments;
import com.confia.charges.domain.AdjustableCharge;
import com.confia.charges.domain.ChargeBalance;
import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import java.util.List;

/** What the use cases of the adjustments share: the balance of a charge, derived from its total, its payments and its adjustments. */
final class AdjustmentSupport {

    private AdjustmentSupport() {
    }

    /** What is outstanding on the charge now; the caller holds the lock of the student sub-account when it decides on it. */
    static ChargeBalance balanceOf(ChargeRepository charges, ChargePayments payments, InstitutionId institution,
            AdjustableCharge charge) {
        Money none = Money.zero(charge.total().currency());
        Money allocated = payments.allocatedByCharge(institution, List.of(charge.id())).getOrDefault(charge.id(), none);
        Money adjusted = charges.adjustedByCharge(institution, List.of(charge.id())).getOrDefault(charge.id(), none);
        return ChargeBalance.of(charge.total(), allocated, adjusted, charge.voided());
    }
}
