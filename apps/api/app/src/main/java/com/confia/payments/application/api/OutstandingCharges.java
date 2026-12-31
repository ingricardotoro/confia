package com.confia.payments.application.api;

import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Output port, read-only, through which {@code collections} asks {@code payments} what the active charges of a student stand at
 * (docs/cortes/collections-dunning-rules.md): per charge, its total, what payments that were not reversed covered and what approved
 * adjustments in favor of the student took off. It answers with plain types: no type of the {@code payments} domain crosses the
 * boundary. Scoped to the institution given; it never writes, takes no lock and opens no transaction, so it runs inside the
 * transaction of the caller. What is outstanding is not decided here: the caller subtracts, so nothing is stored.
 */
public interface OutstandingCharges {

    /** The active (not voided) charges of the student in every currency, in no particular order. */
    List<OutstandingCharge> of(InstitutionId institutionId, UUID studentId);

    /**
     * An active charge with what it stands at; {@code conceptCode} is null when the concept has no readable code. The three amounts
     * are in the currency of the charge.
     */
    record OutstandingCharge(UUID chargeId, String conceptCode, LocalDate dueOn, Money total, Money allocated,
            Money adjusted) {

        public OutstandingCharge {
            Objects.requireNonNull(chargeId, "chargeId");
            Objects.requireNonNull(dueOn, "dueOn");
            Objects.requireNonNull(total, "total");
            Objects.requireNonNull(allocated, "allocated");
            Objects.requireNonNull(adjusted, "adjusted");
        }
    }
}
