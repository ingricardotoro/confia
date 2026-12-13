package com.confia.payments.application;

import com.confia.charges.application.api.PayableCharges;
import com.confia.kernel.CurrencyCode;
import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import com.confia.payments.domain.OpenCharge;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The charges of a student that can still receive money, as the allocation sees them: the active (not voided) charges of the
 * currency with what was already allocated to each by payments that were not reversed and what approved adjustments took off. It
 * is the one reading shared by the registration of a payment and by the application of a credit balance, so both see the same
 * pending amounts. It runs inside the transaction of the caller, which has already locked the sub-account of the student, and
 * subtracts nothing itself: {@link OpenCharge#pending()} does.
 */
final class OpenCharges {

    private OpenCharges() {
    }

    static List<OpenCharge> of(PayableCharges charges, PaymentAllocationRepository allocations, InstitutionId institution,
            UUID studentId, CurrencyCode currency) {
        List<PayableCharges.ActiveCharge> active = charges.activeCharges(institution, studentId, currency);
        Map<UUID, Money> allocated = allocations.allocatedByCharge(institution,
                active.stream().map(PayableCharges.ActiveCharge::chargeId).toList());
        Money none = Money.zero(currency);
        List<OpenCharge> open = new ArrayList<>();
        for (PayableCharges.ActiveCharge charge : active) {
            open.add(new OpenCharge(charge.chargeId(), charge.paymentConceptId(), charge.conceptCode(),
                    charge.periodStart(), charge.dueOn(), charge.total(), allocated.getOrDefault(charge.chargeId(), none),
                    charge.adjusted()));
        }
        return open;
    }
}
