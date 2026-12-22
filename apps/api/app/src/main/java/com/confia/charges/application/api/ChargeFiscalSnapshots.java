package com.confia.charges.application.api;

import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import com.confia.kernel.Percentage;
import java.util.Collection;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Output port, read-only, through which {@code invoicing} asks {@code charges} what each charge a payment was applied to looked like
 * when it was accrued (docs/cortes/invoicing-invoice-issuance.md): the concept and the period it names and its total, discount and
 * tax with the rate it was taxed at, all frozen on the charge at accrual. It runs inside the transaction of the caller, opens none,
 * takes no lock and writes nothing: a charge never changes after its accrual, so there is nothing to lock.
 */
public interface ChargeFiscalSnapshots {

    /**
     * The snapshots of these charges, by charge, voided charges included; an identifier that is not a charge of the institution is
     * absent.
     */
    Map<UUID, ChargeFiscalSnapshot> snapshots(InstitutionId institutionId, Collection<UUID> chargeIds);

    /**
     * What a charge asked: {@code total} is its base less its discount plus its tax. {@code taxRatePercent} is {@code null} when the
     * charge is exempt, and then {@code taxAmount} is zero. {@code conceptName} is {@code null} when the concept has no readable
     * name.
     */
    record ChargeFiscalSnapshot(UUID chargeId, String conceptName, String periodLabel, Money total, Money discount,
            Money taxAmount, Percentage taxRatePercent) {

        public ChargeFiscalSnapshot {
            Objects.requireNonNull(chargeId, "chargeId");
            Objects.requireNonNull(periodLabel, "periodLabel");
            Objects.requireNonNull(total, "total");
            Objects.requireNonNull(discount, "discount");
            Objects.requireNonNull(taxAmount, "taxAmount");
        }
    }
}
