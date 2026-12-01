package com.confia.charges.infrastructure;

import static confia.generated.jooq.tables.ChargesCharge.CHARGES_CHARGE;
import static confia.generated.jooq.tables.ChargesManualChargeDecision.CHARGES_MANUAL_CHARGE_DECISION;
import static confia.generated.jooq.tables.ChargesManualChargeRequest.CHARGES_MANUAL_CHARGE_REQUEST;

import com.confia.charges.application.ManualChargeFilter;
import com.confia.charges.application.ManualChargeRepository;
import com.confia.charges.application.Page;
import com.confia.charges.application.PageRequest;
import com.confia.charges.domain.AccrualPeriod;
import com.confia.charges.domain.ChargeAmounts;
import com.confia.charges.domain.ChargeTax;
import com.confia.charges.domain.ManualChargeAlreadyDecidedException;
import com.confia.charges.domain.ManualChargeDecision;
import com.confia.charges.domain.ManualChargeDecisionKind;
import com.confia.charges.domain.ManualChargeReason;
import com.confia.charges.domain.ManualChargeRequest;
import com.confia.charges.domain.StudentNotEnrolledException;
import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import com.confia.kernel.Percentage;
import com.confia.shared.infrastructure.money.MoneyColumns;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.OrderField;
import org.jooq.Record;
import org.jooq.exception.DataAccessException;
import org.postgresql.util.PSQLException;

/**
 * The jOOQ adapter of {@link ManualChargeRepository} over {@code charges_manual_charge_request}, {@code
 * charges_manual_charge_decision} and the {@code MANUAL} rows of {@code charges_charge}. It inserts and reads: no statement here updates
 * or deletes anything, and the database refuses them to every role (INV-47). Amounts go through {@link MoneyColumns} and nowhere else.
 *
 * <p>A write the database refuses becomes a domain error by the {@code SQLState} and the name of the constraint the server reports,
 * never by message text: the second use of a key, the second decision on a request and a student without an enrollment. Every other
 * failure is rethrown untouched, so it reaches the translator of the edge as an internal error and its message never reaches a client.
 */
public final class JooqManualChargeRepository implements ManualChargeRepository {

    private static final String UNIQUE_VIOLATION = "23505";
    private static final String CHECK_VIOLATION = "23514";
    private static final String REQUEST_KEY_INDEX = "charges_manual_charge_request_key_uq";
    private static final String DECISION_KEY_INDEX = "charges_manual_charge_decision_key_uq";
    private static final String DECISION_REQUEST_INDEX = "charges_manual_charge_decision_request_uq";
    private static final String ENROLLED_CHECK = "charges_manual_charge_request_enrolled_chk";
    private static final String MANUAL = "MANUAL";

    private final DSLContext dsl;

    public JooqManualChargeRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public void insertRequest(InstitutionId institution, ManualChargeRequest request) {
        try {
            insertRequestRow(institution, request);
        } catch (DataAccessException e) {
            if (REQUEST_KEY_INDEX.equals(violatedConstraint(e, UNIQUE_VIOLATION))) {
                throw new RequestKeyTakenException();
            }
            if (ENROLLED_CHECK.equals(violatedConstraint(e, CHECK_VIOLATION))) {
                throw new StudentNotEnrolledException();
            }
            throw e;
        }
    }

    private void insertRequestRow(InstitutionId institution, ManualChargeRequest request) {
        ChargeAmounts amounts = request.amounts();
        ChargeTax tax = request.tax();
        dsl.insertInto(CHARGES_MANUAL_CHARGE_REQUEST)
                .set(CHARGES_MANUAL_CHARGE_REQUEST.INSTITUTION_ID, institution.value())
                .set(CHARGES_MANUAL_CHARGE_REQUEST.ID, request.id())
                .set(CHARGES_MANUAL_CHARGE_REQUEST.STUDENT_ID, request.studentId())
                .set(CHARGES_MANUAL_CHARGE_REQUEST.PAYMENT_CONCEPT_ID, request.paymentConceptId())
                .set(CHARGES_MANUAL_CHARGE_REQUEST.CONCEPT_CATEGORY, request.conceptCategory())
                .set(CHARGES_MANUAL_CHARGE_REQUEST.PERIOD_START, request.period().start())
                .set(CHARGES_MANUAL_CHARGE_REQUEST.PERIOD_END, request.period().end())
                .set(CHARGES_MANUAL_CHARGE_REQUEST.PERIOD_LABEL, request.period().label())
                .set(CHARGES_MANUAL_CHARGE_REQUEST.DUE_ON, request.period().dueOn())
                .set(CHARGES_MANUAL_CHARGE_REQUEST.BASE_AMOUNT, MoneyColumns.amountColumn(amounts.base()))
                .set(CHARGES_MANUAL_CHARGE_REQUEST.BASE_CURRENCY, MoneyColumns.currencyColumn(amounts.base()))
                .set(CHARGES_MANUAL_CHARGE_REQUEST.TAX_AMOUNT, MoneyColumns.amountColumn(amounts.tax()))
                .set(CHARGES_MANUAL_CHARGE_REQUEST.TAX_CURRENCY, MoneyColumns.currencyColumn(amounts.tax()))
                .set(CHARGES_MANUAL_CHARGE_REQUEST.TOTAL_AMOUNT, MoneyColumns.amountColumn(amounts.total()))
                .set(CHARGES_MANUAL_CHARGE_REQUEST.TOTAL_CURRENCY, MoneyColumns.currencyColumn(amounts.total()))
                .set(CHARGES_MANUAL_CHARGE_REQUEST.IS_TAXABLE, tax.taxable())
                .set(CHARGES_MANUAL_CHARGE_REQUEST.TAX_RATE_ID, tax.taxRateId())
                .set(CHARGES_MANUAL_CHARGE_REQUEST.TAX_RATE_PERIOD_ID, tax.taxRatePeriodId())
                .set(CHARGES_MANUAL_CHARGE_REQUEST.TAX_RATE_PERCENT, tax.percent() == null ? null : tax.percent().value())
                .set(CHARGES_MANUAL_CHARGE_REQUEST.REASON, request.reason().text())
                .set(CHARGES_MANUAL_CHARGE_REQUEST.REQUESTED_BY, request.requestedBy())
                .set(CHARGES_MANUAL_CHARGE_REQUEST.REQUESTED_AT, ChargesWrites.toDatabase(request.requestedAt()))
                .set(CHARGES_MANUAL_CHARGE_REQUEST.REQUEST_KEY, request.requestKey())
                .set(CHARGES_MANUAL_CHARGE_REQUEST.REQUEST_HASH, request.requestHash())
                .execute();
    }

    @Override
    public Optional<ManualChargeRequest> findRequest(InstitutionId institution, UUID requestId) {
        return dsl.selectFrom(CHARGES_MANUAL_CHARGE_REQUEST)
                .where(CHARGES_MANUAL_CHARGE_REQUEST.INSTITUTION_ID.eq(institution.value()))
                .and(CHARGES_MANUAL_CHARGE_REQUEST.ID.eq(requestId))
                .fetchOptional(JooqManualChargeRepository::toRequest);
    }

    @Override
    public Optional<ManualChargeRequest> findRequestByKey(InstitutionId institution, String requestKey) {
        return dsl.selectFrom(CHARGES_MANUAL_CHARGE_REQUEST)
                .where(CHARGES_MANUAL_CHARGE_REQUEST.INSTITUTION_ID.eq(institution.value()))
                .and(CHARGES_MANUAL_CHARGE_REQUEST.REQUEST_KEY.eq(requestKey))
                .fetchOptional(JooqManualChargeRepository::toRequest);
    }

    @Override
    public void insertCharge(InstitutionId institution, UUID chargeId, ManualChargeRequest request, UUID ledgerTransactionId,
            UUID createdBy) {
        ChargeAmounts amounts = request.amounts();
        ChargeTax tax = request.tax();
        dsl.insertInto(CHARGES_CHARGE)
                .set(CHARGES_CHARGE.INSTITUTION_ID, institution.value())
                .set(CHARGES_CHARGE.ID, chargeId)
                .set(CHARGES_CHARGE.STUDENT_ID, request.studentId())
                .set(CHARGES_CHARGE.PAYMENT_CONCEPT_ID, request.paymentConceptId())
                .set(CHARGES_CHARGE.CONCEPT_CATEGORY, request.conceptCategory())
                .set(CHARGES_CHARGE.ORIGIN, MANUAL)
                .set(CHARGES_CHARGE.PERIOD_START, request.period().start())
                .set(CHARGES_CHARGE.PERIOD_END, request.period().end())
                .set(CHARGES_CHARGE.PERIOD_LABEL, request.period().label())
                .set(CHARGES_CHARGE.PRICING_DATE, request.period().start())
                .set(CHARGES_CHARGE.DUE_ON, request.period().dueOn())
                .set(CHARGES_CHARGE.BASE_AMOUNT, MoneyColumns.amountColumn(amounts.base()))
                .set(CHARGES_CHARGE.BASE_CURRENCY, MoneyColumns.currencyColumn(amounts.base()))
                .set(CHARGES_CHARGE.DISCOUNT_AMOUNT, MoneyColumns.amountColumn(amounts.discount()))
                .set(CHARGES_CHARGE.DISCOUNT_CURRENCY, MoneyColumns.currencyColumn(amounts.discount()))
                .set(CHARGES_CHARGE.TAX_AMOUNT, MoneyColumns.amountColumn(amounts.tax()))
                .set(CHARGES_CHARGE.TAX_CURRENCY, MoneyColumns.currencyColumn(amounts.tax()))
                .set(CHARGES_CHARGE.TOTAL_AMOUNT, MoneyColumns.amountColumn(amounts.total()))
                .set(CHARGES_CHARGE.TOTAL_CURRENCY, MoneyColumns.currencyColumn(amounts.total()))
                .set(CHARGES_CHARGE.IS_TAXABLE, tax.taxable())
                .set(CHARGES_CHARGE.TAX_RATE_ID, tax.taxRateId())
                .set(CHARGES_CHARGE.TAX_RATE_PERIOD_ID, tax.taxRatePeriodId())
                .set(CHARGES_CHARGE.TAX_RATE_PERCENT, tax.percent() == null ? null : tax.percent().value())
                .set(CHARGES_CHARGE.LEDGER_TRANSACTION_ID, ledgerTransactionId)
                .set(CHARGES_CHARGE.CREATED_BY, createdBy)
                .execute();
    }

    @Override
    public void insertDecision(InstitutionId institution, ManualChargeDecision decision) {
        try {
            dsl.insertInto(CHARGES_MANUAL_CHARGE_DECISION)
                    .set(CHARGES_MANUAL_CHARGE_DECISION.INSTITUTION_ID, institution.value())
                    .set(CHARGES_MANUAL_CHARGE_DECISION.ID, decision.id())
                    .set(CHARGES_MANUAL_CHARGE_DECISION.REQUEST_ID, decision.requestId())
                    .set(CHARGES_MANUAL_CHARGE_DECISION.DECISION, decision.kind().name())
                    .set(CHARGES_MANUAL_CHARGE_DECISION.REASON, decision.reason() == null ? null : decision.reason().text())
                    .set(CHARGES_MANUAL_CHARGE_DECISION.CHARGE_ID, decision.chargeId())
                    .set(CHARGES_MANUAL_CHARGE_DECISION.DECIDED_BY, decision.decidedBy())
                    .set(CHARGES_MANUAL_CHARGE_DECISION.DECIDED_AT, ChargesWrites.toDatabase(decision.decidedAt()))
                    .set(CHARGES_MANUAL_CHARGE_DECISION.REQUEST_KEY, decision.requestKey())
                    .set(CHARGES_MANUAL_CHARGE_DECISION.REQUEST_HASH, decision.requestHash())
                    .execute();
        } catch (DataAccessException e) {
            String index = violatedConstraint(e, UNIQUE_VIOLATION);
            if (DECISION_KEY_INDEX.equals(index)) {
                throw new RequestKeyTakenException();
            }
            if (DECISION_REQUEST_INDEX.equals(index)) {
                throw new ManualChargeAlreadyDecidedException();
            }
            throw e;
        }
    }

    @Override
    public Optional<ManualChargeDecision> findDecision(InstitutionId institution, UUID requestId) {
        return dsl.selectFrom(CHARGES_MANUAL_CHARGE_DECISION)
                .where(CHARGES_MANUAL_CHARGE_DECISION.INSTITUTION_ID.eq(institution.value()))
                .and(CHARGES_MANUAL_CHARGE_DECISION.REQUEST_ID.eq(requestId))
                .fetchOptional(JooqManualChargeRepository::toDecision);
    }

    @Override
    public Optional<ManualChargeDecision> findDecisionByKey(InstitutionId institution, String requestKey) {
        return dsl.selectFrom(CHARGES_MANUAL_CHARGE_DECISION)
                .where(CHARGES_MANUAL_CHARGE_DECISION.INSTITUTION_ID.eq(institution.value()))
                .and(CHARGES_MANUAL_CHARGE_DECISION.REQUEST_KEY.eq(requestKey))
                .fetchOptional(JooqManualChargeRepository::toDecision);
    }

    @Override
    public Optional<ManualChargeFile> find(InstitutionId institution, UUID requestId) {
        return findRequest(institution, requestId)
                .map(request -> new ManualChargeFile(request, findDecision(institution, requestId).orElse(null)));
    }

    @Override
    public Page<ManualChargeFile> list(InstitutionId institution, ManualChargeFilter filter, PageRequest page, Instant now) {
        Condition where = CHARGES_MANUAL_CHARGE_REQUEST.INSTITUTION_ID.eq(institution.value());
        if (filter.studentId() != null) {
            where = where.and(CHARGES_MANUAL_CHARGE_REQUEST.STUDENT_ID.eq(filter.studentId()));
        }
        // A request nobody decided is pending until 72 hours have passed: it is expired when it was made before now minus 72 hours.
        var cutoff = ChargesWrites.toDatabase(now.minus(Duration.ofHours(72)));
        if (filter.statusOrNull() != null) {
            where = where.and(switch (filter.statusOrNull()) {
                case PENDING -> CHARGES_MANUAL_CHARGE_DECISION.ID.isNull()
                        .and(CHARGES_MANUAL_CHARGE_REQUEST.REQUESTED_AT.ge(cutoff));
                case EXPIRED -> CHARGES_MANUAL_CHARGE_DECISION.ID.isNull()
                        .and(CHARGES_MANUAL_CHARGE_REQUEST.REQUESTED_AT.lt(cutoff));
                case APPROVED -> CHARGES_MANUAL_CHARGE_DECISION.DECISION.eq(ManualChargeDecisionKind.APPROVED.name());
                case REJECTED -> CHARGES_MANUAL_CHARGE_DECISION.DECISION.eq(ManualChargeDecisionKind.REJECTED.name());
            });
        }
        long total = dsl.selectCount().from(CHARGES_MANUAL_CHARGE_REQUEST).leftJoin(CHARGES_MANUAL_CHARGE_DECISION)
                .on(CHARGES_MANUAL_CHARGE_DECISION.INSTITUTION_ID.eq(CHARGES_MANUAL_CHARGE_REQUEST.INSTITUTION_ID))
                .and(CHARGES_MANUAL_CHARGE_DECISION.REQUEST_ID.eq(CHARGES_MANUAL_CHARGE_REQUEST.ID))
                .where(where).fetchOne(0, long.class);
        List<Field<?>> columns = new ArrayList<>(List.of(CHARGES_MANUAL_CHARGE_REQUEST.fields()));
        columns.addAll(List.of(CHARGES_MANUAL_CHARGE_DECISION.fields()));
        List<ManualChargeFile> files = dsl.select(columns)
                .from(CHARGES_MANUAL_CHARGE_REQUEST).leftJoin(CHARGES_MANUAL_CHARGE_DECISION)
                .on(CHARGES_MANUAL_CHARGE_DECISION.INSTITUTION_ID.eq(CHARGES_MANUAL_CHARGE_REQUEST.INSTITUTION_ID))
                .and(CHARGES_MANUAL_CHARGE_DECISION.REQUEST_ID.eq(CHARGES_MANUAL_CHARGE_REQUEST.ID))
                .where(where)
                .orderBy(orders(page))
                .limit(page.size()).offset(page.offset())
                .fetch(row -> new ManualChargeFile(toRequest(row.into(CHARGES_MANUAL_CHARGE_REQUEST)),
                        row.get(CHARGES_MANUAL_CHARGE_DECISION.ID) == null ? null
                                : toDecision(row.into(CHARGES_MANUAL_CHARGE_DECISION))));
        return new Page<>(files, total, page.page(), page.size());
    }

    /** The sort field was checked against {@code ManualChargeFilter.SORT_FIELDS} by the request; anything else is a defect, not an input. */
    private static OrderField<?> order(PageRequest page) {
        var field = switch (page.sortField()) {
            case "requestedAt" -> CHARGES_MANUAL_CHARGE_REQUEST.REQUESTED_AT;
            case "dueOn" -> CHARGES_MANUAL_CHARGE_REQUEST.DUE_ON;
            case "total" -> CHARGES_MANUAL_CHARGE_REQUEST.TOTAL_AMOUNT;
            default -> throw new IllegalArgumentException("unknown sort field");
        };
        return page.ascending() ? field.asc() : field.desc();
    }

    /** A sort by total goes by currency first: amounts of two currencies are not comparable. */
    private static List<OrderField<?>> orders(PageRequest page) {
        List<OrderField<?>> fields = new ArrayList<>();
        if (page.sortField().equals("total")) {
            fields.add(CHARGES_MANUAL_CHARGE_REQUEST.TOTAL_CURRENCY.asc());
        }
        fields.add(order(page));
        fields.add(CHARGES_MANUAL_CHARGE_REQUEST.ID.asc());
        return fields;
    }

    private static ManualChargeRequest toRequest(Record row) {
        Money base = MoneyColumns.toMoney(row.get(CHARGES_MANUAL_CHARGE_REQUEST.BASE_AMOUNT),
                row.get(CHARGES_MANUAL_CHARGE_REQUEST.BASE_CURRENCY));
        Money taxAmount = MoneyColumns.toMoney(row.get(CHARGES_MANUAL_CHARGE_REQUEST.TAX_AMOUNT),
                row.get(CHARGES_MANUAL_CHARGE_REQUEST.TAX_CURRENCY));
        Money total = MoneyColumns.toMoney(row.get(CHARGES_MANUAL_CHARGE_REQUEST.TOTAL_AMOUNT),
                row.get(CHARGES_MANUAL_CHARGE_REQUEST.TOTAL_CURRENCY));
        ChargeAmounts amounts = new ChargeAmounts(base, Money.zero(base.currency()), taxAmount, total);
        ChargeTax tax = new ChargeTax(taxAmount, row.get(CHARGES_MANUAL_CHARGE_REQUEST.TAX_RATE_ID),
                row.get(CHARGES_MANUAL_CHARGE_REQUEST.TAX_RATE_PERIOD_ID),
                row.get(CHARGES_MANUAL_CHARGE_REQUEST.TAX_RATE_PERCENT) == null ? null
                        : Percentage.of(row.get(CHARGES_MANUAL_CHARGE_REQUEST.TAX_RATE_PERCENT)));
        AccrualPeriod period = new AccrualPeriod(row.get(CHARGES_MANUAL_CHARGE_REQUEST.PERIOD_START),
                row.get(CHARGES_MANUAL_CHARGE_REQUEST.PERIOD_END), row.get(CHARGES_MANUAL_CHARGE_REQUEST.DUE_ON),
                row.get(CHARGES_MANUAL_CHARGE_REQUEST.PERIOD_LABEL));
        return new ManualChargeRequest(row.get(CHARGES_MANUAL_CHARGE_REQUEST.ID),
                row.get(CHARGES_MANUAL_CHARGE_REQUEST.STUDENT_ID), row.get(CHARGES_MANUAL_CHARGE_REQUEST.PAYMENT_CONCEPT_ID),
                row.get(CHARGES_MANUAL_CHARGE_REQUEST.CONCEPT_CATEGORY), period, amounts, tax,
                ManualChargeReason.of(row.get(CHARGES_MANUAL_CHARGE_REQUEST.REASON)),
                row.get(CHARGES_MANUAL_CHARGE_REQUEST.REQUESTED_BY),
                ChargesWrites.fromDatabase(row.get(CHARGES_MANUAL_CHARGE_REQUEST.REQUESTED_AT)),
                row.get(CHARGES_MANUAL_CHARGE_REQUEST.REQUEST_KEY),
                row.get(CHARGES_MANUAL_CHARGE_REQUEST.REQUEST_HASH).strip());
    }

    private static ManualChargeDecision toDecision(Record row) {
        String reason = row.get(CHARGES_MANUAL_CHARGE_DECISION.REASON);
        return new ManualChargeDecision(row.get(CHARGES_MANUAL_CHARGE_DECISION.ID),
                row.get(CHARGES_MANUAL_CHARGE_DECISION.REQUEST_ID),
                ManualChargeDecisionKind.valueOf(row.get(CHARGES_MANUAL_CHARGE_DECISION.DECISION)),
                reason == null ? null : ManualChargeReason.of(reason), row.get(CHARGES_MANUAL_CHARGE_DECISION.CHARGE_ID),
                row.get(CHARGES_MANUAL_CHARGE_DECISION.DECIDED_BY),
                ChargesWrites.fromDatabase(row.get(CHARGES_MANUAL_CHARGE_DECISION.DECIDED_AT)),
                row.get(CHARGES_MANUAL_CHARGE_DECISION.REQUEST_KEY),
                row.get(CHARGES_MANUAL_CHARGE_DECISION.REQUEST_HASH).strip());
    }

    private static String violatedConstraint(Throwable failure, String sqlState) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof PSQLException postgres && sqlState.equals(postgres.getSQLState())
                    && postgres.getServerErrorMessage() != null) {
                return postgres.getServerErrorMessage().getConstraint();
            }
        }
        return null;
    }
}
