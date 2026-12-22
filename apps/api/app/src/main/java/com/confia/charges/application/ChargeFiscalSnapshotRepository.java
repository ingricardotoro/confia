package com.confia.charges.application;

import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import com.confia.kernel.Percentage;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Output port, read-only, of what the charges froze at accrual for an invoice: the concept, the period and the amounts. */
public interface ChargeFiscalSnapshotRepository {

    /** The rows of these charges of the institution; an identifier that is not one of them is absent. */
    List<Row> find(InstitutionId institution, Collection<UUID> chargeIds);

    /** A charge as an invoice needs it; {@code taxRatePercent} is {@code null} for an exempt charge. */
    record Row(UUID id, UUID paymentConceptId, String periodLabel, Money total, Money discount, Money taxAmount,
            boolean taxable, Percentage taxRatePercent) {
    }
}
