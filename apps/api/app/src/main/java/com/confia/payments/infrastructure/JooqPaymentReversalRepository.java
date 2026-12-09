package com.confia.payments.infrastructure;

import static confia.generated.jooq.tables.PaymentsPayment.PAYMENTS_PAYMENT;
import static confia.generated.jooq.tables.PaymentsPaymentReversalDecision.PAYMENTS_PAYMENT_REVERSAL_DECISION;
import static confia.generated.jooq.tables.PaymentsPaymentReversalRequest.PAYMENTS_PAYMENT_REVERSAL_REQUEST;

import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import com.confia.payments.application.Page;
import com.confia.payments.application.PageRequest;
import com.confia.payments.application.PaymentReversalRepository;
import com.confia.payments.application.RequestKeyTakenException;
import com.confia.payments.application.ReversalFilter;
import com.confia.payments.domain.PaymentReversalAlreadyDecidedException;
import com.confia.payments.domain.PaymentReversalDecision;
import com.confia.payments.domain.PaymentReversalRequest;
import com.confia.payments.domain.ReversalDecisionKind;
import com.confia.payments.domain.ReversalReason;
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

/**
 * The jOOQ adapter of {@link PaymentReversalRepository} over {@code payments_payment_reversal_request} and {@code
 * payments_payment_reversal_decision}. It inserts and reads: no statement here updates or deletes anything, and the database refuses
 * them to every role. Amounts go through {@link MoneyColumns} and nowhere else.
 *
 * <p>A write the database refuses becomes a domain error by the {@code SQLState} and the name of the constraint the server reports,
 * never by message text: the second use of a key and the second decision on a request. Every other failure is rethrown untouched, so
 * it reaches the translator of the edge as an internal error and its message never reaches a client.
 */
public final class JooqPaymentReversalRepository implements PaymentReversalRepository {

    private static final String UNIQUE_VIOLATION = "23505";
    private static final String REQUEST_KEY_INDEX = "payments_payment_reversal_request_key_uq";
    private static final String DECISION_KEY_INDEX = "payments_payment_reversal_decision_key_uq";
    private static final String DECISION_REQUEST_INDEX = "payments_payment_reversal_decision_request_uq";

    private final DSLContext dsl;

    public JooqPaymentReversalRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public void insertRequest(InstitutionId institution, PaymentReversalRequest request) {
        try {
            dsl.insertInto(PAYMENTS_PAYMENT_REVERSAL_REQUEST)
                    .set(PAYMENTS_PAYMENT_REVERSAL_REQUEST.INSTITUTION_ID, institution.value())
                    .set(PAYMENTS_PAYMENT_REVERSAL_REQUEST.ID, request.id())
                    .set(PAYMENTS_PAYMENT_REVERSAL_REQUEST.PAYMENT_ID, request.paymentId())
                    .set(PAYMENTS_PAYMENT_REVERSAL_REQUEST.STUDENT_ID, request.studentId())
                    .set(PAYMENTS_PAYMENT_REVERSAL_REQUEST.AMOUNT, MoneyColumns.amountColumn(request.amount()))
                    .set(PAYMENTS_PAYMENT_REVERSAL_REQUEST.CURRENCY, MoneyColumns.currencyColumn(request.amount()))
                    .set(PAYMENTS_PAYMENT_REVERSAL_REQUEST.REASON, request.reason().text())
                    .set(PAYMENTS_PAYMENT_REVERSAL_REQUEST.REQUESTED_BY, request.requestedBy())
                    .set(PAYMENTS_PAYMENT_REVERSAL_REQUEST.REQUESTED_AT, PaymentsWrites.toDatabase(request.requestedAt()))
                    .set(PAYMENTS_PAYMENT_REVERSAL_REQUEST.REQUEST_KEY, request.requestKey())
                    .set(PAYMENTS_PAYMENT_REVERSAL_REQUEST.REQUEST_HASH, request.requestHash())
                    .execute();
        } catch (DataAccessException e) {
            if (REQUEST_KEY_INDEX.equals(PaymentsWrites.violatedConstraint(e, UNIQUE_VIOLATION))) {
                throw new RequestKeyTakenException();
            }
            throw e;
        }
    }

    @Override
    public Optional<PaymentReversalRequest> findRequest(InstitutionId institution, UUID requestId) {
        return dsl.selectFrom(PAYMENTS_PAYMENT_REVERSAL_REQUEST)
                .where(PAYMENTS_PAYMENT_REVERSAL_REQUEST.INSTITUTION_ID.eq(institution.value()))
                .and(PAYMENTS_PAYMENT_REVERSAL_REQUEST.ID.eq(requestId))
                .fetchOptional(JooqPaymentReversalRepository::toRequest);
    }

    @Override
    public Optional<PaymentReversalRequest> findRequestByKey(InstitutionId institution, String requestKey) {
        return dsl.selectFrom(PAYMENTS_PAYMENT_REVERSAL_REQUEST)
                .where(PAYMENTS_PAYMENT_REVERSAL_REQUEST.INSTITUTION_ID.eq(institution.value()))
                .and(PAYMENTS_PAYMENT_REVERSAL_REQUEST.REQUEST_KEY.eq(requestKey))
                .fetchOptional(JooqPaymentReversalRepository::toRequest);
    }

    @Override
    public void insertDecision(InstitutionId institution, PaymentReversalDecision decision) {
        try {
            dsl.insertInto(PAYMENTS_PAYMENT_REVERSAL_DECISION)
                    .set(PAYMENTS_PAYMENT_REVERSAL_DECISION.INSTITUTION_ID, institution.value())
                    .set(PAYMENTS_PAYMENT_REVERSAL_DECISION.ID, decision.id())
                    .set(PAYMENTS_PAYMENT_REVERSAL_DECISION.REQUEST_ID, decision.requestId())
                    .set(PAYMENTS_PAYMENT_REVERSAL_DECISION.DECISION, decision.kind().name())
                    .set(PAYMENTS_PAYMENT_REVERSAL_DECISION.REASON, decision.reason() == null ? null : decision.reason().text())
                    .set(PAYMENTS_PAYMENT_REVERSAL_DECISION.LEDGER_TRANSACTION_ID, decision.ledgerTransactionId())
                    .set(PAYMENTS_PAYMENT_REVERSAL_DECISION.CASH_MOVEMENT_ID, decision.cashMovementId())
                    .set(PAYMENTS_PAYMENT_REVERSAL_DECISION.DECIDED_BY, decision.decidedBy())
                    .set(PAYMENTS_PAYMENT_REVERSAL_DECISION.DECIDED_AT, PaymentsWrites.toDatabase(decision.decidedAt()))
                    .set(PAYMENTS_PAYMENT_REVERSAL_DECISION.REQUEST_KEY, decision.requestKey())
                    .set(PAYMENTS_PAYMENT_REVERSAL_DECISION.REQUEST_HASH, decision.requestHash())
                    .execute();
        } catch (DataAccessException e) {
            String index = PaymentsWrites.violatedConstraint(e, UNIQUE_VIOLATION);
            if (DECISION_KEY_INDEX.equals(index)) {
                throw new RequestKeyTakenException();
            }
            if (DECISION_REQUEST_INDEX.equals(index)) {
                throw new PaymentReversalAlreadyDecidedException();
            }
            throw e;
        }
    }

    @Override
    public Optional<PaymentReversalDecision> findDecision(InstitutionId institution, UUID requestId) {
        return dsl.selectFrom(PAYMENTS_PAYMENT_REVERSAL_DECISION)
                .where(PAYMENTS_PAYMENT_REVERSAL_DECISION.INSTITUTION_ID.eq(institution.value()))
                .and(PAYMENTS_PAYMENT_REVERSAL_DECISION.REQUEST_ID.eq(requestId))
                .fetchOptional(JooqPaymentReversalRepository::toDecision);
    }

    @Override
    public Optional<PaymentReversalDecision> findDecisionByKey(InstitutionId institution, String requestKey) {
        return dsl.selectFrom(PAYMENTS_PAYMENT_REVERSAL_DECISION)
                .where(PAYMENTS_PAYMENT_REVERSAL_DECISION.INSTITUTION_ID.eq(institution.value()))
                .and(PAYMENTS_PAYMENT_REVERSAL_DECISION.REQUEST_KEY.eq(requestKey))
                .fetchOptional(JooqPaymentReversalRepository::toDecision);
    }

    @Override
    public Optional<ReversalFile> find(InstitutionId institution, UUID requestId) {
        return findRequest(institution, requestId)
                .map(request -> new ReversalFile(request, findDecision(institution, requestId).orElse(null)));
    }

    @Override
    public Optional<ReversalFile> findLatestByPayment(InstitutionId institution, UUID paymentId) {
        return dsl.selectFrom(PAYMENTS_PAYMENT_REVERSAL_REQUEST)
                .where(PAYMENTS_PAYMENT_REVERSAL_REQUEST.INSTITUTION_ID.eq(institution.value()))
                .and(PAYMENTS_PAYMENT_REVERSAL_REQUEST.PAYMENT_ID.eq(paymentId))
                .orderBy(PAYMENTS_PAYMENT_REVERSAL_REQUEST.REQUESTED_AT.desc(), PAYMENTS_PAYMENT_REVERSAL_REQUEST.ID.desc())
                .limit(1).fetchOptional(JooqPaymentReversalRepository::toRequest)
                .map(request -> new ReversalFile(request, findDecision(institution, request.id()).orElse(null)));
    }

    @Override
    public Page<ReversalFile> list(InstitutionId institution, ReversalFilter filter, PageRequest page, Instant now) {
        Condition where = PAYMENTS_PAYMENT_REVERSAL_REQUEST.INSTITUTION_ID.eq(institution.value());
        if (filter.studentId() != null) {
            where = where.and(PAYMENTS_PAYMENT_REVERSAL_REQUEST.STUDENT_ID.eq(filter.studentId()));
        }
        if (filter.registeredBy() != null) {
            where = where.and(PAYMENTS_PAYMENT.REGISTERED_BY.eq(filter.registeredBy()));
        }
        // A request nobody decided is pending until 72 hours have passed: it is expired when it was made before now minus 72 hours.
        var cutoff = PaymentsWrites.toDatabase(now.minus(Duration.ofHours(72)));
        if (filter.statusOrNull() != null) {
            where = where.and(switch (filter.statusOrNull()) {
                case PENDING -> PAYMENTS_PAYMENT_REVERSAL_DECISION.ID.isNull()
                        .and(PAYMENTS_PAYMENT_REVERSAL_REQUEST.REQUESTED_AT.ge(cutoff));
                case EXPIRED -> PAYMENTS_PAYMENT_REVERSAL_DECISION.ID.isNull()
                        .and(PAYMENTS_PAYMENT_REVERSAL_REQUEST.REQUESTED_AT.lt(cutoff));
                case APPROVED -> PAYMENTS_PAYMENT_REVERSAL_DECISION.DECISION.eq(ReversalDecisionKind.APPROVED.name());
                case REJECTED -> PAYMENTS_PAYMENT_REVERSAL_DECISION.DECISION.eq(ReversalDecisionKind.REJECTED.name());
            });
        }
        long total = dsl.selectCount().from(PAYMENTS_PAYMENT_REVERSAL_REQUEST).join(PAYMENTS_PAYMENT)
                .on(PAYMENTS_PAYMENT.INSTITUTION_ID.eq(PAYMENTS_PAYMENT_REVERSAL_REQUEST.INSTITUTION_ID))
                .and(PAYMENTS_PAYMENT.ID.eq(PAYMENTS_PAYMENT_REVERSAL_REQUEST.PAYMENT_ID))
                .leftJoin(PAYMENTS_PAYMENT_REVERSAL_DECISION)
                .on(PAYMENTS_PAYMENT_REVERSAL_DECISION.INSTITUTION_ID.eq(PAYMENTS_PAYMENT_REVERSAL_REQUEST.INSTITUTION_ID))
                .and(PAYMENTS_PAYMENT_REVERSAL_DECISION.REQUEST_ID.eq(PAYMENTS_PAYMENT_REVERSAL_REQUEST.ID))
                .where(where).fetchOne(0, long.class);
        List<Field<?>> columns = new ArrayList<>(List.of(PAYMENTS_PAYMENT_REVERSAL_REQUEST.fields()));
        columns.addAll(List.of(PAYMENTS_PAYMENT_REVERSAL_DECISION.fields()));
        List<ReversalFile> files = dsl.select(columns)
                .from(PAYMENTS_PAYMENT_REVERSAL_REQUEST).join(PAYMENTS_PAYMENT)
                .on(PAYMENTS_PAYMENT.INSTITUTION_ID.eq(PAYMENTS_PAYMENT_REVERSAL_REQUEST.INSTITUTION_ID))
                .and(PAYMENTS_PAYMENT.ID.eq(PAYMENTS_PAYMENT_REVERSAL_REQUEST.PAYMENT_ID))
                .leftJoin(PAYMENTS_PAYMENT_REVERSAL_DECISION)
                .on(PAYMENTS_PAYMENT_REVERSAL_DECISION.INSTITUTION_ID.eq(PAYMENTS_PAYMENT_REVERSAL_REQUEST.INSTITUTION_ID))
                .and(PAYMENTS_PAYMENT_REVERSAL_DECISION.REQUEST_ID.eq(PAYMENTS_PAYMENT_REVERSAL_REQUEST.ID))
                .where(where)
                .orderBy(orders(page))
                .limit(page.size()).offset(page.offset())
                .fetch(row -> new ReversalFile(toRequest(row.into(PAYMENTS_PAYMENT_REVERSAL_REQUEST)),
                        row.get(PAYMENTS_PAYMENT_REVERSAL_DECISION.ID) == null ? null
                                : toDecision(row.into(PAYMENTS_PAYMENT_REVERSAL_DECISION))));
        return new Page<>(files, total, page.page(), page.size());
    }

    /** The sort field was checked against {@code ReversalFilter.SORT_FIELDS} by the request; anything else is a defect. */
    private static OrderField<?> order(PageRequest page) {
        var field = switch (page.sortField()) {
            case "requestedAt" -> PAYMENTS_PAYMENT_REVERSAL_REQUEST.REQUESTED_AT;
            case "amount" -> PAYMENTS_PAYMENT_REVERSAL_REQUEST.AMOUNT;
            default -> throw new IllegalArgumentException("unknown sort field");
        };
        return page.ascending() ? field.asc() : field.desc();
    }

    private static List<OrderField<?>> orders(PageRequest page) {
        List<OrderField<?>> fields = new ArrayList<>();
        if (page.sortField().equals("amount")) {
            fields.add(PAYMENTS_PAYMENT_REVERSAL_REQUEST.CURRENCY.asc());
        }
        fields.add(order(page));
        fields.add(PAYMENTS_PAYMENT_REVERSAL_REQUEST.ID.asc());
        return fields;
    }

    private static PaymentReversalRequest toRequest(Record row) {
        Money amount = MoneyColumns.toMoney(row.get(PAYMENTS_PAYMENT_REVERSAL_REQUEST.AMOUNT),
                row.get(PAYMENTS_PAYMENT_REVERSAL_REQUEST.CURRENCY));
        return new PaymentReversalRequest(row.get(PAYMENTS_PAYMENT_REVERSAL_REQUEST.ID),
                row.get(PAYMENTS_PAYMENT_REVERSAL_REQUEST.PAYMENT_ID), row.get(PAYMENTS_PAYMENT_REVERSAL_REQUEST.STUDENT_ID),
                amount, ReversalReason.of(row.get(PAYMENTS_PAYMENT_REVERSAL_REQUEST.REASON)),
                row.get(PAYMENTS_PAYMENT_REVERSAL_REQUEST.REQUESTED_BY),
                PaymentsWrites.fromDatabase(row.get(PAYMENTS_PAYMENT_REVERSAL_REQUEST.REQUESTED_AT)),
                row.get(PAYMENTS_PAYMENT_REVERSAL_REQUEST.REQUEST_KEY),
                row.get(PAYMENTS_PAYMENT_REVERSAL_REQUEST.REQUEST_HASH).strip());
    }

    private static PaymentReversalDecision toDecision(Record row) {
        String reason = row.get(PAYMENTS_PAYMENT_REVERSAL_DECISION.REASON);
        return new PaymentReversalDecision(row.get(PAYMENTS_PAYMENT_REVERSAL_DECISION.ID),
                row.get(PAYMENTS_PAYMENT_REVERSAL_DECISION.REQUEST_ID),
                ReversalDecisionKind.valueOf(row.get(PAYMENTS_PAYMENT_REVERSAL_DECISION.DECISION)),
                reason == null ? null : ReversalReason.of(reason),
                row.get(PAYMENTS_PAYMENT_REVERSAL_DECISION.LEDGER_TRANSACTION_ID),
                row.get(PAYMENTS_PAYMENT_REVERSAL_DECISION.CASH_MOVEMENT_ID),
                row.get(PAYMENTS_PAYMENT_REVERSAL_DECISION.DECIDED_BY),
                PaymentsWrites.fromDatabase(row.get(PAYMENTS_PAYMENT_REVERSAL_DECISION.DECIDED_AT)),
                row.get(PAYMENTS_PAYMENT_REVERSAL_DECISION.REQUEST_KEY),
                row.get(PAYMENTS_PAYMENT_REVERSAL_DECISION.REQUEST_HASH).strip());
    }
}
