package com.confia.charges.domain;

import com.confia.kernel.Money;
import java.util.Objects;
import java.util.UUID;

/** A charge as an adjustment sees it: who owes it, its total and whether it was voided. It is read, never changed (INV-47). */
public record AdjustableCharge(UUID id, UUID studentId, Money total, boolean voided) {

    public AdjustableCharge {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(studentId, "studentId");
        Objects.requireNonNull(total, "total");
    }
}
