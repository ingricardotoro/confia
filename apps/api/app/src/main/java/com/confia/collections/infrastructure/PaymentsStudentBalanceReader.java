package com.confia.collections.infrastructure;

import com.confia.collections.application.StudentBalanceReader;
import com.confia.collections.domain.ChargeBalance;
import com.confia.kernel.InstitutionId;
import com.confia.payments.application.api.OutstandingCharges;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Adapts the public API of {@code payments} to the port of the simulation: plain values in, a {@link ChargeBalance} out. */
public final class PaymentsStudentBalanceReader implements StudentBalanceReader {

    private final OutstandingCharges outstanding;

    public PaymentsStudentBalanceReader(OutstandingCharges outstanding) {
        this.outstanding = Objects.requireNonNull(outstanding, "outstanding");
    }

    @Override
    public List<ChargeBalance> chargesOf(InstitutionId institutionId, UUID studentId) {
        return outstanding.of(institutionId, studentId).stream()
                .map(charge -> new ChargeBalance(charge.chargeId(), charge.conceptCode(), charge.dueOn(), charge.total(),
                        charge.allocated(), charge.adjusted()))
                .toList();
    }
}
