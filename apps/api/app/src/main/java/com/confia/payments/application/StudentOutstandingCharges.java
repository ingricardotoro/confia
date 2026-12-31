package com.confia.payments.application;

import com.confia.charges.application.api.PayableCharges;
import com.confia.kernel.CurrencyCode;
import com.confia.kernel.InstitutionId;
import com.confia.payments.application.api.OutstandingCharges;
import com.confia.payments.domain.OpenCharge;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * What {@code collections} reads of the charges of a student: the same reading the allocation of a payment uses ({@link
 * OpenCharges}), so a simulation and a payment see the same totals, allocations and adjustments, for every currency. It only reads
 * and runs inside the transaction of the caller.
 */
public final class StudentOutstandingCharges implements OutstandingCharges {

    private final PayableCharges charges;
    private final PaymentAllocationRepository allocations;

    public StudentOutstandingCharges(PayableCharges charges, PaymentAllocationRepository allocations) {
        this.charges = Objects.requireNonNull(charges, "charges");
        this.allocations = Objects.requireNonNull(allocations, "allocations");
    }

    @Override
    public List<OutstandingCharge> of(InstitutionId institutionId, UUID studentId) {
        List<OutstandingCharge> all = new ArrayList<>();
        for (CurrencyCode currency : CurrencyCode.values()) {
            for (OpenCharge charge : OpenCharges.of(charges, allocations, institutionId, studentId, currency)) {
                all.add(new OutstandingCharge(charge.chargeId(), charge.conceptCode(), charge.dueOn(), charge.total(),
                        charge.allocated(), charge.adjusted()));
            }
        }
        return all;
    }
}
