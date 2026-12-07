package com.confia.charges.infrastructure;

import static confia.generated.jooq.tables.ChargesAdjustmentDecision.CHARGES_ADJUSTMENT_DECISION;
import static confia.generated.jooq.tables.ChargesAdjustmentRequest.CHARGES_ADJUSTMENT_REQUEST;

import com.confia.charges.application.AdjustmentFilter;
import com.confia.charges.application.AdjustmentRepository;
import com.confia.charges.application.Page;
import com.confia.charges.application.PageRequest;
import com.confia.charges.domain.AdjustmentAlreadyDecidedException;
import com.confia.charges.domain.AdjustmentDecision;
import com.confia.charges.domain.AdjustmentRequest;
import com.confia.charges.domain.ManualChargeDecisionKind;
import com.confia.charges.domain.ManualChargeReason;
import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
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
 * The jOOQ adapter of {@link AdjustmentRepository} over {@code charges_adjustment_request} and {@code charges_adjustment_decision}. It
 * inserts and reads: no statement here updates or deletes anything, and the database refuses them to every role (INV-47). Amounts go
 * through {@link MoneyColumns} and nowhere else.
 *
 * <p>A write the database refuses becomes a domain error by the {@code SQLState} and the name of the constraint the server reports,
 * never by message text: the second use of a key and the second decision on a request. Every other failure is rethrown untouched, so it
 * reaches the translator of the edge as an internal error and its message never reaches a client.
 */
public final class JooqAdjustmentRepository implements AdjustmentRepository {

    private static final String UNIQUE_VIOLATION = "23505";
    private static final String REQUEST_KEY_INDEX = "charges_adjustment_request_key_uq";
    private static final String DECISION_KEY_INDEX = "charges_adjustment_decision_key_uq";
    private static final String DECISION_REQUEST_INDEX = "charges_adjustment_decision_request_uq";

    private final DSLContext dsl;

    public JooqAdjustmentRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public void insertRequest(InstitutionId institution, AdjustmentRequest request) {
        try {
            dsl.insertInto(CHARGES_ADJUSTMENT_REQUEST)
                    .set(CHARGES_ADJUSTMENT_REQUEST.INSTITUTION_ID, institution.value())
                    .set(CHARGES_ADJUSTMENT_REQUEST.ID, request.id())
                    .set(CHARGES_ADJUSTMENT_REQUEST.CHARGE_ID, request.chargeId())
                    .set(CHARGES_ADJUSTMENT_REQUEST.STUDENT_ID, request.studentId())
                    .set(CHARGES_ADJUSTMENT_REQUEST.AMOUNT, MoneyColumns.amountColumn(request.amount()))
                    .set(CHARGES_ADJUSTMENT_REQUEST.CURRENCY, MoneyColumns.currencyColumn(request.amount()))
                    .set(CHARGES_ADJUSTMENT_REQUEST.REASON, request.reason().text())
                    .set(CHARGES_ADJUSTMENT_REQUEST.REQUESTED_BY, request.requestedBy())
                    .set(CHARGES_ADJUSTMENT_REQUEST.REQUESTED_AT, ChargesWrites.toDatabase(request.requestedAt()))
                    .set(CHARGES_ADJUSTMENT_REQUEST.REQUEST_KEY, request.requestKey())
                    .set(CHARGES_ADJUSTMENT_REQUEST.REQUEST_HASH, request.requestHash())
                    .execute();
        } catch (DataAccessException e) {
            if (REQUEST_KEY_INDEX.equals(violatedConstraint(e, UNIQUE_VIOLATION))) {
                throw new RequestKeyTakenException();
            }
            throw e;
        }
    }

    @Override
    public Optional<AdjustmentRequest> findRequest(InstitutionId institution, UUID requestId) {
        return dsl.selectFrom(CHARGES_ADJUSTMENT_REQUEST)
                .where(CHARGES_ADJUSTMENT_REQUEST.INSTITUTION_ID.eq(institution.value()))
                .and(CHARGES_ADJUSTMENT_REQUEST.ID.eq(requestId))
                .fetchOptional(JooqAdjustmentRepository::toRequest);
    }

    @Override
    public Optional<AdjustmentRequest> findRequestByKey(InstitutionId institution, String requestKey) {
        return dsl.selectFrom(CHARGES_ADJUSTMENT_REQUEST)
                .where(CHARGES_ADJUSTMENT_REQUEST.INSTITUTION_ID.eq(institution.value()))
                .and(CHARGES_ADJUSTMENT_REQUEST.REQUEST_KEY.eq(requestKey))
                .fetchOptional(JooqAdjustmentRepository::toRequest);
    }

    @Override
    public void insertDecision(InstitutionId institution, AdjustmentDecision decision) {
        try {
            dsl.insertInto(CHARGES_ADJUSTMENT_DECISION)
                    .set(CHARGES_ADJUSTMENT_DECISION.INSTITUTION_ID, institution.value())
                    .set(CHARGES_ADJUSTMENT_DECISION.ID, decision.id())
                    .set(CHARGES_ADJUSTMENT_DECISION.REQUEST_ID, decision.requestId())
                    .set(CHARGES_ADJUSTMENT_DECISION.DECISION, decision.kind().name())
                    .set(CHARGES_ADJUSTMENT_DECISION.REASON, decision.reason() == null ? null : decision.reason().text())
                    .set(CHARGES_ADJUSTMENT_DECISION.LEDGER_TRANSACTION_ID, decision.ledgerTransactionId())
                    .set(CHARGES_ADJUSTMENT_DECISION.DECIDED_BY, decision.decidedBy())
                    .set(CHARGES_ADJUSTMENT_DECISION.DECIDED_AT, ChargesWrites.toDatabase(decision.decidedAt()))
                    .set(CHARGES_ADJUSTMENT_DECISION.REQUEST_KEY, decision.requestKey())
                    .set(CHARGES_ADJUSTMENT_DECISION.REQUEST_HASH, decision.requestHash())
                    .execute();
        } catch (DataAccessException e) {
            String index = violatedConstraint(e, UNIQUE_VIOLATION);
            if (DECISION_KEY_INDEX.equals(index)) {
                throw new RequestKeyTakenException();
            }
            if (DECISION_REQUEST_INDEX.equals(index)) {
                throw new AdjustmentAlreadyDecidedException();
            }
            throw e;
        }
    }

    @Override
    public Optional<AdjustmentDecision> findDecision(InstitutionId institution, UUID requestId) {
        return dsl.selectFrom(CHARGES_ADJUSTMENT_DECISION)
                .where(CHARGES_ADJUSTMENT_DECISION.INSTITUTION_ID.eq(institution.value()))
                .and(CHARGES_ADJUSTMENT_DECISION.REQUEST_ID.eq(requestId))
                .fetchOptional(JooqAdjustmentRepository::toDecision);
    }

    @Override
    public Optional<AdjustmentDecision> findDecisionByKey(InstitutionId institution, String requestKey) {
        return dsl.selectFrom(CHARGES_ADJUSTMENT_DECISION)
                .where(CHARGES_ADJUSTMENT_DECISION.INSTITUTION_ID.eq(institution.value()))
                .and(CHARGES_ADJUSTMENT_DECISION.REQUEST_KEY.eq(requestKey))
                .fetchOptional(JooqAdjustmentRepository::toDecision);
    }

    @Override
    public Optional<AdjustmentFile> find(InstitutionId institution, UUID requestId) {
        return findRequest(institution, requestId)
                .map(request -> new AdjustmentFile(request, findDecision(institution, requestId).orElse(null)));
    }

    @Override
    public Page<AdjustmentFile> list(InstitutionId institution, AdjustmentFilter filter, PageRequest page, Instant now) {
        Condition where = CHARGES_ADJUSTMENT_REQUEST.INSTITUTION_ID.eq(institution.value());
        if (filter.studentId() != null) {
            where = where.and(CHARGES_ADJUSTMENT_REQUEST.STUDENT_ID.eq(filter.studentId()));
        }
        // A request nobody decided is pending until 72 hours have passed: it is expired when it was made before now minus 72 hours.
        var cutoff = ChargesWrites.toDatabase(now.minus(Duration.ofHours(72)));
        if (filter.statusOrNull() != null) {
            where = where.and(switch (filter.statusOrNull()) {
                case PENDING -> CHARGES_ADJUSTMENT_DECISION.ID.isNull()
                        .and(CHARGES_ADJUSTMENT_REQUEST.REQUESTED_AT.ge(cutoff));
                case EXPIRED -> CHARGES_ADJUSTMENT_DECISION.ID.isNull()
                        .and(CHARGES_ADJUSTMENT_REQUEST.REQUESTED_AT.lt(cutoff));
                case APPROVED -> CHARGES_ADJUSTMENT_DECISION.DECISION.eq(ManualChargeDecisionKind.APPROVED.name());
                case REJECTED -> CHARGES_ADJUSTMENT_DECISION.DECISION.eq(ManualChargeDecisionKind.REJECTED.name());
            });
        }
        long total = dsl.selectCount().from(CHARGES_ADJUSTMENT_REQUEST).leftJoin(CHARGES_ADJUSTMENT_DECISION)
                .on(CHARGES_ADJUSTMENT_DECISION.INSTITUTION_ID.eq(CHARGES_ADJUSTMENT_REQUEST.INSTITUTION_ID))
                .and(CHARGES_ADJUSTMENT_DECISION.REQUEST_ID.eq(CHARGES_ADJUSTMENT_REQUEST.ID))
                .where(where).fetchOne(0, long.class);
        List<Field<?>> columns = new ArrayList<>(List.of(CHARGES_ADJUSTMENT_REQUEST.fields()));
        columns.addAll(List.of(CHARGES_ADJUSTMENT_DECISION.fields()));
        List<AdjustmentFile> files = dsl.select(columns)
                .from(CHARGES_ADJUSTMENT_REQUEST).leftJoin(CHARGES_ADJUSTMENT_DECISION)
                .on(CHARGES_ADJUSTMENT_DECISION.INSTITUTION_ID.eq(CHARGES_ADJUSTMENT_REQUEST.INSTITUTION_ID))
                .and(CHARGES_ADJUSTMENT_DECISION.REQUEST_ID.eq(CHARGES_ADJUSTMENT_REQUEST.ID))
                .where(where)
                .orderBy(orders(page))
                .limit(page.size()).offset(page.offset())
                .fetch(row -> new AdjustmentFile(toRequest(row.into(CHARGES_ADJUSTMENT_REQUEST)),
                        row.get(CHARGES_ADJUSTMENT_DECISION.ID) == null ? null
                                : toDecision(row.into(CHARGES_ADJUSTMENT_DECISION))));
        return new Page<>(files, total, page.page(), page.size());
    }

    /** The sort field was checked against {@code AdjustmentFilter.SORT_FIELDS} by the request; anything else is a defect, not an input. */
    private static OrderField<?> order(PageRequest page) {
        var field = switch (page.sortField()) {
            case "requestedAt" -> CHARGES_ADJUSTMENT_REQUEST.REQUESTED_AT;
            case "amount" -> CHARGES_ADJUSTMENT_REQUEST.AMOUNT;
            default -> throw new IllegalArgumentException("unknown sort field");
        };
        return page.ascending() ? field.asc() : field.desc();
    }

    /** A sort by amount goes by currency first: amounts of two currencies are not comparable. */
    private static List<OrderField<?>> orders(PageRequest page) {
        List<OrderField<?>> fields = new ArrayList<>();
        if (page.sortField().equals("amount")) {
            fields.add(CHARGES_ADJUSTMENT_REQUEST.CURRENCY.asc());
        }
        fields.add(order(page));
        fields.add(CHARGES_ADJUSTMENT_REQUEST.ID.asc());
        return fields;
    }

    private static AdjustmentRequest toRequest(Record row) {
        Money amount = MoneyColumns.toMoney(row.get(CHARGES_ADJUSTMENT_REQUEST.AMOUNT),
                row.get(CHARGES_ADJUSTMENT_REQUEST.CURRENCY));
        return new AdjustmentRequest(row.get(CHARGES_ADJUSTMENT_REQUEST.ID), row.get(CHARGES_ADJUSTMENT_REQUEST.CHARGE_ID),
                row.get(CHARGES_ADJUSTMENT_REQUEST.STUDENT_ID), amount,
                ManualChargeReason.of(row.get(CHARGES_ADJUSTMENT_REQUEST.REASON)),
                row.get(CHARGES_ADJUSTMENT_REQUEST.REQUESTED_BY),
                ChargesWrites.fromDatabase(row.get(CHARGES_ADJUSTMENT_REQUEST.REQUESTED_AT)),
                row.get(CHARGES_ADJUSTMENT_REQUEST.REQUEST_KEY), row.get(CHARGES_ADJUSTMENT_REQUEST.REQUEST_HASH).strip());
    }

    private static AdjustmentDecision toDecision(Record row) {
        String reason = row.get(CHARGES_ADJUSTMENT_DECISION.REASON);
        return new AdjustmentDecision(row.get(CHARGES_ADJUSTMENT_DECISION.ID), row.get(CHARGES_ADJUSTMENT_DECISION.REQUEST_ID),
                ManualChargeDecisionKind.valueOf(row.get(CHARGES_ADJUSTMENT_DECISION.DECISION)),
                reason == null ? null : ManualChargeReason.of(reason),
                row.get(CHARGES_ADJUSTMENT_DECISION.LEDGER_TRANSACTION_ID), row.get(CHARGES_ADJUSTMENT_DECISION.DECIDED_BY),
                ChargesWrites.fromDatabase(row.get(CHARGES_ADJUSTMENT_DECISION.DECIDED_AT)),
                row.get(CHARGES_ADJUSTMENT_DECISION.REQUEST_KEY), row.get(CHARGES_ADJUSTMENT_DECISION.REQUEST_HASH).strip());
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
