package com.confia.charges.infrastructure;

import static confia.generated.jooq.tables.ChargesCharge.CHARGES_CHARGE;

import com.confia.charges.application.ChargeFiscalSnapshotRepository;
import com.confia.kernel.InstitutionId;
import com.confia.kernel.Percentage;
import com.confia.shared.infrastructure.money.MoneyColumns;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.jooq.DSLContext;

/**
 * The jOOQ adapter of {@link ChargeFiscalSnapshotRepository} over {@code charges_charge}. It only reads; amounts come out through
 * {@link MoneyColumns}, never built by hand.
 */
public final class JooqChargeFiscalSnapshotRepository implements ChargeFiscalSnapshotRepository {

    private final DSLContext dsl;

    public JooqChargeFiscalSnapshotRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public List<Row> find(InstitutionId institution, Collection<UUID> chargeIds) {
        if (chargeIds.isEmpty()) {
            return List.of();
        }
        return dsl.selectFrom(CHARGES_CHARGE)
                .where(CHARGES_CHARGE.INSTITUTION_ID.eq(institution.value()))
                .and(CHARGES_CHARGE.ID.in(chargeIds))
                .fetch(row -> new Row(row.getId(), row.getPaymentConceptId(), row.getPeriodLabel(),
                        MoneyColumns.toMoney(row.getTotalAmount(), row.getTotalCurrency()),
                        MoneyColumns.toMoney(row.getDiscountAmount(), row.getDiscountCurrency()),
                        MoneyColumns.toMoney(row.getTaxAmount(), row.getTaxCurrency()), row.getIsTaxable(),
                        row.getTaxRatePercent() == null ? null : Percentage.of(row.getTaxRatePercent())));
    }
}
