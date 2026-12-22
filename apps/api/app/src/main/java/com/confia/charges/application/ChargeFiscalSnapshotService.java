package com.confia.charges.application;

import com.confia.catalog.application.directory.PaymentConceptDirectory;
import com.confia.catalog.application.directory.PaymentConceptLabel;
import com.confia.charges.application.api.ChargeFiscalSnapshots;
import com.confia.kernel.InstitutionId;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * The implementation of {@link ChargeFiscalSnapshots}: it names the concept of each charge and hands over the amounts the charge
 * froze at accrual. A charge that is not taxable carries no rate, whatever its row says. It adds no rule of its own and writes
 * nothing.
 */
public final class ChargeFiscalSnapshotService implements ChargeFiscalSnapshots {

    private final ChargeFiscalSnapshotRepository charges;
    private final PaymentConceptDirectory concepts;

    public ChargeFiscalSnapshotService(ChargeFiscalSnapshotRepository charges, PaymentConceptDirectory concepts) {
        this.charges = Objects.requireNonNull(charges, "charges");
        this.concepts = Objects.requireNonNull(concepts, "concepts");
    }

    @Override
    public Map<UUID, ChargeFiscalSnapshot> snapshots(InstitutionId institutionId, Collection<UUID> chargeIds) {
        if (chargeIds.isEmpty()) {
            return Map.of();
        }
        List<ChargeFiscalSnapshotRepository.Row> rows = charges.find(institutionId, chargeIds);
        Set<UUID> conceptIds = new HashSet<>();
        rows.forEach(row -> conceptIds.add(row.paymentConceptId()));
        Map<UUID, PaymentConceptLabel> labels = concepts.labels(institutionId, conceptIds);
        Map<UUID, ChargeFiscalSnapshot> result = new HashMap<>();
        for (ChargeFiscalSnapshotRepository.Row row : rows) {
            PaymentConceptLabel label = labels.get(row.paymentConceptId());
            result.put(row.id(), new ChargeFiscalSnapshot(row.id(), label == null ? null : label.name(),
                    row.periodLabel(), row.total(), row.discount(), row.taxAmount(),
                    row.taxable() ? row.taxRatePercent() : null));
        }
        return result;
    }
}
