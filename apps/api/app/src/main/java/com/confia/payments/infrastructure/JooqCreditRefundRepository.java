package com.confia.payments.infrastructure;

import static confia.generated.jooq.tables.PaymentsCreditRefundCancellation.PAYMENTS_CREDIT_REFUND_CANCELLATION;
import static confia.generated.jooq.tables.PaymentsCreditRefundDecision.PAYMENTS_CREDIT_REFUND_DECISION;
import static confia.generated.jooq.tables.PaymentsCreditRefundDelivery.PAYMENTS_CREDIT_REFUND_DELIVERY;
import static confia.generated.jooq.tables.PaymentsCreditRefundLine.PAYMENTS_CREDIT_REFUND_LINE;
import static confia.generated.jooq.tables.PaymentsCreditRefundRequest.PAYMENTS_CREDIT_REFUND_REQUEST;

import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import com.confia.payments.application.CreditRefundRepository;
import com.confia.payments.application.Page;
import com.confia.payments.application.PageRequest;
import com.confia.payments.application.RefundFilter;
import com.confia.payments.application.RequestKeyTakenException;
import com.confia.payments.domain.CreditRefundAlreadyDecidedException;
import com.confia.payments.domain.CreditRefundCancellation;
import com.confia.payments.domain.CreditRefundDecision;
import com.confia.payments.domain.CreditRefundDelivery;
import com.confia.payments.domain.CreditRefundLine;
import com.confia.payments.domain.CreditRefundRequest;
import com.confia.payments.domain.PaymentMethod;
import com.confia.payments.domain.RefundDecisionKind;
import com.confia.payments.domain.RefundReason;
import com.confia.payments.domain.TransferReference;
import com.confia.shared.infrastructure.money.MoneyColumns;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jooq.Condition;
import org.jooq.DSLContext;
import org.jooq.Field;
import org.jooq.OrderField;
import org.jooq.Record;
import org.jooq.exception.DataAccessException;
import org.jooq.impl.DSL;

/**
 * The jOOQ adapter of {@link CreditRefundRepository} over {@code payments_credit_refund_request}, {@code
 * payments_credit_refund_decision}, {@code payments_credit_refund_line}, {@code payments_credit_refund_cancellation} and {@code
 * payments_credit_refund_delivery}. It inserts and reads: no statement here updates or deletes anything, and the database refuses
 * them to every role. Amounts go through {@link MoneyColumns} and nowhere else.
 *
 * <p>A write the database refuses becomes a domain error by the {@code SQLState} and the name of the constraint the server reports,
 * never by message text: the second use of a key and the second decision, cancellation or delivery of a request. Every other
 * failure is rethrown untouched, so it reaches the translator of the edge as an internal error and its message never reaches a
 * client.
 */
public final class JooqCreditRefundRepository implements CreditRefundRepository {

    private static final String UNIQUE_VIOLATION = "23505";
    private static final String REQUEST_KEY_INDEX = "payments_credit_refund_request_key_uq";
    private static final String DECISION_KEY_INDEX = "payments_credit_refund_decision_key_uq";
    private static final String DECISION_REQUEST_INDEX = "payments_credit_refund_decision_request_uq";
    private static final String CANCELLATION_KEY_INDEX = "payments_credit_refund_cancellation_key_uq";
    private static final String CANCELLATION_REQUEST_INDEX = "payments_credit_refund_cancellation_request_uq";
    private static final String DELIVERY_KEY_INDEX = "payments_credit_refund_delivery_key_uq";
    private static final String DELIVERY_REQUEST_INDEX = "payments_credit_refund_delivery_request_uq";

    private final DSLContext dsl;

    public JooqCreditRefundRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public void insertRequest(InstitutionId institution, CreditRefundRequest request) {
        try {
            dsl.insertInto(PAYMENTS_CREDIT_REFUND_REQUEST)
                    .set(PAYMENTS_CREDIT_REFUND_REQUEST.INSTITUTION_ID, institution.value())
                    .set(PAYMENTS_CREDIT_REFUND_REQUEST.ID, request.id())
                    .set(PAYMENTS_CREDIT_REFUND_REQUEST.STUDENT_ID, request.studentId())
                    .set(PAYMENTS_CREDIT_REFUND_REQUEST.GUARDIAN_ID, request.guardianId())
                    .set(PAYMENTS_CREDIT_REFUND_REQUEST.METHOD, request.method().name())
                    .set(PAYMENTS_CREDIT_REFUND_REQUEST.CURRENCY, MoneyColumns.currencyColumn(request.amount()))
                    .set(PAYMENTS_CREDIT_REFUND_REQUEST.AMOUNT, MoneyColumns.amountColumn(request.amount()))
                    .set(PAYMENTS_CREDIT_REFUND_REQUEST.REASON, request.reason().text())
                    .set(PAYMENTS_CREDIT_REFUND_REQUEST.REQUESTED_BY, request.requestedBy())
                    .set(PAYMENTS_CREDIT_REFUND_REQUEST.REQUESTED_AT, PaymentsWrites.toDatabase(request.requestedAt()))
                    .set(PAYMENTS_CREDIT_REFUND_REQUEST.REQUEST_KEY, request.requestKey())
                    .set(PAYMENTS_CREDIT_REFUND_REQUEST.REQUEST_HASH, request.requestHash())
                    .execute();
        } catch (DataAccessException e) {
            if (REQUEST_KEY_INDEX.equals(PaymentsWrites.violatedConstraint(e, UNIQUE_VIOLATION))) {
                throw new RequestKeyTakenException();
            }
            throw e;
        }
    }

    @Override
    public Optional<CreditRefundRequest> findRequest(InstitutionId institution, UUID requestId) {
        return dsl.selectFrom(PAYMENTS_CREDIT_REFUND_REQUEST)
                .where(PAYMENTS_CREDIT_REFUND_REQUEST.INSTITUTION_ID.eq(institution.value()))
                .and(PAYMENTS_CREDIT_REFUND_REQUEST.ID.eq(requestId))
                .fetchOptional(JooqCreditRefundRepository::toRequest);
    }

    @Override
    public Optional<CreditRefundRequest> findRequestByKey(InstitutionId institution, String requestKey) {
        return dsl.selectFrom(PAYMENTS_CREDIT_REFUND_REQUEST)
                .where(PAYMENTS_CREDIT_REFUND_REQUEST.INSTITUTION_ID.eq(institution.value()))
                .and(PAYMENTS_CREDIT_REFUND_REQUEST.REQUEST_KEY.eq(requestKey))
                .fetchOptional(JooqCreditRefundRepository::toRequest);
    }

    @Override
    public void insertDecision(InstitutionId institution, CreditRefundDecision decision) {
        try {
            dsl.insertInto(PAYMENTS_CREDIT_REFUND_DECISION)
                    .set(PAYMENTS_CREDIT_REFUND_DECISION.INSTITUTION_ID, institution.value())
                    .set(PAYMENTS_CREDIT_REFUND_DECISION.ID, decision.id())
                    .set(PAYMENTS_CREDIT_REFUND_DECISION.REQUEST_ID, decision.requestId())
                    .set(PAYMENTS_CREDIT_REFUND_DECISION.DECISION, decision.kind().name())
                    .set(PAYMENTS_CREDIT_REFUND_DECISION.REASON, decision.reason() == null ? null : decision.reason().text())
                    .set(PAYMENTS_CREDIT_REFUND_DECISION.DECIDED_BY, decision.decidedBy())
                    .set(PAYMENTS_CREDIT_REFUND_DECISION.DECIDED_AT, PaymentsWrites.toDatabase(decision.decidedAt()))
                    .set(PAYMENTS_CREDIT_REFUND_DECISION.REQUEST_KEY, decision.requestKey())
                    .set(PAYMENTS_CREDIT_REFUND_DECISION.REQUEST_HASH, decision.requestHash())
                    .execute();
        } catch (DataAccessException e) {
            String index = PaymentsWrites.violatedConstraint(e, UNIQUE_VIOLATION);
            if (DECISION_KEY_INDEX.equals(index)) {
                throw new RequestKeyTakenException();
            }
            if (DECISION_REQUEST_INDEX.equals(index)) {
                throw new CreditRefundAlreadyDecidedException();
            }
            throw e;
        }
    }

    @Override
    public Optional<CreditRefundDecision> findDecision(InstitutionId institution, UUID requestId) {
        return dsl.selectFrom(PAYMENTS_CREDIT_REFUND_DECISION)
                .where(PAYMENTS_CREDIT_REFUND_DECISION.INSTITUTION_ID.eq(institution.value()))
                .and(PAYMENTS_CREDIT_REFUND_DECISION.REQUEST_ID.eq(requestId))
                .fetchOptional(JooqCreditRefundRepository::toDecision);
    }

    @Override
    public Optional<CreditRefundDecision> findDecisionByKey(InstitutionId institution, String requestKey) {
        return dsl.selectFrom(PAYMENTS_CREDIT_REFUND_DECISION)
                .where(PAYMENTS_CREDIT_REFUND_DECISION.INSTITUTION_ID.eq(institution.value()))
                .and(PAYMENTS_CREDIT_REFUND_DECISION.REQUEST_KEY.eq(requestKey))
                .fetchOptional(JooqCreditRefundRepository::toDecision);
    }

    @Override
    public void insertLine(InstitutionId institution, UUID decisionId, CreditRefundLine line, int position) {
        dsl.insertInto(PAYMENTS_CREDIT_REFUND_LINE)
                .set(PAYMENTS_CREDIT_REFUND_LINE.INSTITUTION_ID, institution.value())
                .set(PAYMENTS_CREDIT_REFUND_LINE.DECISION_ID, decisionId)
                .set(PAYMENTS_CREDIT_REFUND_LINE.PAYMENT_ID, line.paymentId())
                .set(PAYMENTS_CREDIT_REFUND_LINE.CURRENCY, MoneyColumns.currencyColumn(line.amount()))
                .set(PAYMENTS_CREDIT_REFUND_LINE.AMOUNT, MoneyColumns.amountColumn(line.amount()))
                .set(PAYMENTS_CREDIT_REFUND_LINE.POSITION, position)
                .execute();
    }

    @Override
    public Map<UUID, List<CreditRefundLine>> linesOf(InstitutionId institution, Collection<UUID> decisionIds) {
        Map<UUID, List<CreditRefundLine>> lines = new HashMap<>();
        if (decisionIds.isEmpty()) {
            return lines;
        }
        dsl.selectFrom(PAYMENTS_CREDIT_REFUND_LINE)
                .where(PAYMENTS_CREDIT_REFUND_LINE.INSTITUTION_ID.eq(institution.value()))
                .and(PAYMENTS_CREDIT_REFUND_LINE.DECISION_ID.in(decisionIds))
                .orderBy(PAYMENTS_CREDIT_REFUND_LINE.DECISION_ID.asc(), PAYMENTS_CREDIT_REFUND_LINE.POSITION.asc())
                .forEach(row -> lines.computeIfAbsent(row.get(PAYMENTS_CREDIT_REFUND_LINE.DECISION_ID), id -> new ArrayList<>())
                        .add(new CreditRefundLine(row.get(PAYMENTS_CREDIT_REFUND_LINE.PAYMENT_ID),
                                MoneyColumns.toMoney(row.get(PAYMENTS_CREDIT_REFUND_LINE.AMOUNT),
                                        row.get(PAYMENTS_CREDIT_REFUND_LINE.CURRENCY)))));
        return lines;
    }

    @Override
    public void insertCancellation(InstitutionId institution, CreditRefundCancellation cancellation) {
        try {
            dsl.insertInto(PAYMENTS_CREDIT_REFUND_CANCELLATION)
                    .set(PAYMENTS_CREDIT_REFUND_CANCELLATION.INSTITUTION_ID, institution.value())
                    .set(PAYMENTS_CREDIT_REFUND_CANCELLATION.ID, cancellation.id())
                    .set(PAYMENTS_CREDIT_REFUND_CANCELLATION.REQUEST_ID, cancellation.requestId())
                    .set(PAYMENTS_CREDIT_REFUND_CANCELLATION.REASON, cancellation.reason().text())
                    .set(PAYMENTS_CREDIT_REFUND_CANCELLATION.CANCELLED_BY, cancellation.cancelledBy())
                    .set(PAYMENTS_CREDIT_REFUND_CANCELLATION.CANCELLED_AT, PaymentsWrites.toDatabase(cancellation.cancelledAt()))
                    .set(PAYMENTS_CREDIT_REFUND_CANCELLATION.REQUEST_KEY, cancellation.requestKey())
                    .set(PAYMENTS_CREDIT_REFUND_CANCELLATION.REQUEST_HASH, cancellation.requestHash())
                    .execute();
        } catch (DataAccessException e) {
            String index = PaymentsWrites.violatedConstraint(e, UNIQUE_VIOLATION);
            if (CANCELLATION_KEY_INDEX.equals(index)) {
                throw new RequestKeyTakenException();
            }
            if (CANCELLATION_REQUEST_INDEX.equals(index)) {
                throw new CreditRefundAlreadyDecidedException();
            }
            throw e;
        }
    }

    @Override
    public Optional<CreditRefundCancellation> findCancellation(InstitutionId institution, UUID requestId) {
        return dsl.selectFrom(PAYMENTS_CREDIT_REFUND_CANCELLATION)
                .where(PAYMENTS_CREDIT_REFUND_CANCELLATION.INSTITUTION_ID.eq(institution.value()))
                .and(PAYMENTS_CREDIT_REFUND_CANCELLATION.REQUEST_ID.eq(requestId))
                .fetchOptional(JooqCreditRefundRepository::toCancellation);
    }

    @Override
    public Optional<CreditRefundCancellation> findCancellationByKey(InstitutionId institution, String requestKey) {
        return dsl.selectFrom(PAYMENTS_CREDIT_REFUND_CANCELLATION)
                .where(PAYMENTS_CREDIT_REFUND_CANCELLATION.INSTITUTION_ID.eq(institution.value()))
                .and(PAYMENTS_CREDIT_REFUND_CANCELLATION.REQUEST_KEY.eq(requestKey))
                .fetchOptional(JooqCreditRefundRepository::toCancellation);
    }

    @Override
    public void insertDelivery(InstitutionId institution, CreditRefundDelivery delivery) {
        try {
            dsl.insertInto(PAYMENTS_CREDIT_REFUND_DELIVERY)
                    .set(PAYMENTS_CREDIT_REFUND_DELIVERY.INSTITUTION_ID, institution.value())
                    .set(PAYMENTS_CREDIT_REFUND_DELIVERY.ID, delivery.id())
                    .set(PAYMENTS_CREDIT_REFUND_DELIVERY.REQUEST_ID, delivery.requestId())
                    .set(PAYMENTS_CREDIT_REFUND_DELIVERY.LEDGER_TRANSACTION_ID, delivery.ledgerTransactionId())
                    .set(PAYMENTS_CREDIT_REFUND_DELIVERY.CASH_SESSION_ID, delivery.cashSessionId())
                    .set(PAYMENTS_CREDIT_REFUND_DELIVERY.CASH_MOVEMENT_ID, delivery.cashMovementId())
                    .set(PAYMENTS_CREDIT_REFUND_DELIVERY.BANK_NAME,
                            delivery.transfer() == null ? null : delivery.transfer().bankName())
                    .set(PAYMENTS_CREDIT_REFUND_DELIVERY.BANK_REFERENCE,
                            delivery.transfer() == null ? null : delivery.transfer().reference())
                    .set(PAYMENTS_CREDIT_REFUND_DELIVERY.DELIVERED_BY, delivery.deliveredBy())
                    .set(PAYMENTS_CREDIT_REFUND_DELIVERY.DELIVERED_AT, PaymentsWrites.toDatabase(delivery.deliveredAt()))
                    .set(PAYMENTS_CREDIT_REFUND_DELIVERY.REQUEST_KEY, delivery.requestKey())
                    .set(PAYMENTS_CREDIT_REFUND_DELIVERY.REQUEST_HASH, delivery.requestHash())
                    .execute();
        } catch (DataAccessException e) {
            String index = PaymentsWrites.violatedConstraint(e, UNIQUE_VIOLATION);
            if (DELIVERY_KEY_INDEX.equals(index)) {
                throw new RequestKeyTakenException();
            }
            if (DELIVERY_REQUEST_INDEX.equals(index)) {
                throw new CreditRefundAlreadyDecidedException();
            }
            throw e;
        }
    }

    @Override
    public Optional<CreditRefundDelivery> findDelivery(InstitutionId institution, UUID requestId) {
        return dsl.selectFrom(PAYMENTS_CREDIT_REFUND_DELIVERY)
                .where(PAYMENTS_CREDIT_REFUND_DELIVERY.INSTITUTION_ID.eq(institution.value()))
                .and(PAYMENTS_CREDIT_REFUND_DELIVERY.REQUEST_ID.eq(requestId))
                .fetchOptional(JooqCreditRefundRepository::toDelivery);
    }

    @Override
    public Optional<CreditRefundDelivery> findDeliveryByKey(InstitutionId institution, String requestKey) {
        return dsl.selectFrom(PAYMENTS_CREDIT_REFUND_DELIVERY)
                .where(PAYMENTS_CREDIT_REFUND_DELIVERY.INSTITUTION_ID.eq(institution.value()))
                .and(PAYMENTS_CREDIT_REFUND_DELIVERY.REQUEST_KEY.eq(requestKey))
                .fetchOptional(JooqCreditRefundRepository::toDelivery);
    }

    @Override
    public Optional<RefundFile> find(InstitutionId institution, UUID requestId) {
        return findRequest(institution, requestId).map(request -> new RefundFile(request,
                findDecision(institution, requestId).orElse(null), findCancellation(institution, requestId).orElse(null),
                findDelivery(institution, requestId).orElse(null)));
    }

    @Override
    public Page<RefundFile> list(InstitutionId institution, RefundFilter filter, PageRequest page, Instant now) {
        Condition where = PAYMENTS_CREDIT_REFUND_REQUEST.INSTITUTION_ID.eq(institution.value());
        if (filter.studentId() != null) {
            where = where.and(PAYMENTS_CREDIT_REFUND_REQUEST.STUDENT_ID.eq(filter.studentId()));
        }
        // A request nobody decided is pending until 72 hours have passed: it is expired when it was made before now minus 72 hours.
        var cutoff = PaymentsWrites.toDatabase(now.minus(Duration.ofHours(72)));
        if (filter.statusOrNull() != null) {
            where = where.and(switch (filter.statusOrNull()) {
                case PENDING -> PAYMENTS_CREDIT_REFUND_DECISION.ID.isNull()
                        .and(PAYMENTS_CREDIT_REFUND_REQUEST.REQUESTED_AT.ge(cutoff));
                case EXPIRED -> PAYMENTS_CREDIT_REFUND_DECISION.ID.isNull()
                        .and(PAYMENTS_CREDIT_REFUND_REQUEST.REQUESTED_AT.lt(cutoff));
                case APPROVED -> PAYMENTS_CREDIT_REFUND_DECISION.DECISION.eq(RefundDecisionKind.APPROVED.name())
                        .and(PAYMENTS_CREDIT_REFUND_CANCELLATION.ID.isNull()).and(PAYMENTS_CREDIT_REFUND_DELIVERY.ID.isNull());
                case REJECTED -> PAYMENTS_CREDIT_REFUND_DECISION.DECISION.eq(RefundDecisionKind.REJECTED.name());
                case CANCELLED -> PAYMENTS_CREDIT_REFUND_CANCELLATION.ID.isNotNull();
                case DELIVERED -> PAYMENTS_CREDIT_REFUND_DELIVERY.ID.isNotNull();
            });
        }
        long total = joined(dsl.selectCount().from(PAYMENTS_CREDIT_REFUND_REQUEST)).where(where).fetchOne(0, long.class);
        List<Field<?>> columns = new ArrayList<>(List.of(PAYMENTS_CREDIT_REFUND_REQUEST.fields()));
        columns.addAll(List.of(PAYMENTS_CREDIT_REFUND_DECISION.fields()));
        columns.addAll(List.of(PAYMENTS_CREDIT_REFUND_CANCELLATION.fields()));
        columns.addAll(List.of(PAYMENTS_CREDIT_REFUND_DELIVERY.fields()));
        List<RefundFile> files = joined(dsl.select(columns).from(PAYMENTS_CREDIT_REFUND_REQUEST))
                .where(where)
                .orderBy(orders(page))
                .limit(page.size()).offset(page.offset())
                .fetch(row -> new RefundFile(toRequest(row.into(PAYMENTS_CREDIT_REFUND_REQUEST)),
                        row.get(PAYMENTS_CREDIT_REFUND_DECISION.ID) == null ? null
                                : toDecision(row.into(PAYMENTS_CREDIT_REFUND_DECISION)),
                        row.get(PAYMENTS_CREDIT_REFUND_CANCELLATION.ID) == null ? null
                                : toCancellation(row.into(PAYMENTS_CREDIT_REFUND_CANCELLATION)),
                        row.get(PAYMENTS_CREDIT_REFUND_DELIVERY.ID) == null ? null
                                : toDelivery(row.into(PAYMENTS_CREDIT_REFUND_DELIVERY))));
        return new Page<>(files, total, page.page(), page.size());
    }

    /** The request with its decision, cancellation and delivery, each of them left joined by the request. */
    private static <R extends Record> org.jooq.SelectJoinStep<R> joined(org.jooq.SelectJoinStep<R> from) {
        return from
                .leftJoin(PAYMENTS_CREDIT_REFUND_DECISION)
                .on(PAYMENTS_CREDIT_REFUND_DECISION.INSTITUTION_ID.eq(PAYMENTS_CREDIT_REFUND_REQUEST.INSTITUTION_ID))
                .and(PAYMENTS_CREDIT_REFUND_DECISION.REQUEST_ID.eq(PAYMENTS_CREDIT_REFUND_REQUEST.ID))
                .leftJoin(PAYMENTS_CREDIT_REFUND_CANCELLATION)
                .on(PAYMENTS_CREDIT_REFUND_CANCELLATION.INSTITUTION_ID.eq(PAYMENTS_CREDIT_REFUND_REQUEST.INSTITUTION_ID))
                .and(PAYMENTS_CREDIT_REFUND_CANCELLATION.REQUEST_ID.eq(PAYMENTS_CREDIT_REFUND_REQUEST.ID))
                .leftJoin(PAYMENTS_CREDIT_REFUND_DELIVERY)
                .on(PAYMENTS_CREDIT_REFUND_DELIVERY.INSTITUTION_ID.eq(PAYMENTS_CREDIT_REFUND_REQUEST.INSTITUTION_ID))
                .and(PAYMENTS_CREDIT_REFUND_DELIVERY.REQUEST_ID.eq(PAYMENTS_CREDIT_REFUND_REQUEST.ID));
    }

    @Override
    public boolean paymentHasRefunds(InstitutionId institution, UUID paymentId) {
        return dsl.fetchExists(dsl.selectOne().from(PAYMENTS_CREDIT_REFUND_LINE)
                .join(PAYMENTS_CREDIT_REFUND_DECISION)
                .on(PAYMENTS_CREDIT_REFUND_DECISION.INSTITUTION_ID.eq(PAYMENTS_CREDIT_REFUND_LINE.INSTITUTION_ID))
                .and(PAYMENTS_CREDIT_REFUND_DECISION.ID.eq(PAYMENTS_CREDIT_REFUND_LINE.DECISION_ID))
                .where(PAYMENTS_CREDIT_REFUND_LINE.INSTITUTION_ID.eq(institution.value()))
                .and(PAYMENTS_CREDIT_REFUND_LINE.PAYMENT_ID.eq(paymentId))
                .andNotExists(DSL.selectOne().from(PAYMENTS_CREDIT_REFUND_CANCELLATION)
                        .where(PAYMENTS_CREDIT_REFUND_CANCELLATION.INSTITUTION_ID.eq(PAYMENTS_CREDIT_REFUND_DECISION.INSTITUTION_ID))
                        .and(PAYMENTS_CREDIT_REFUND_CANCELLATION.REQUEST_ID.eq(PAYMENTS_CREDIT_REFUND_DECISION.REQUEST_ID))));
    }

    /** The sort field was checked against {@code RefundFilter.SORT_FIELDS} by the request; anything else is a defect. */
    private static OrderField<?> order(PageRequest page) {
        var field = switch (page.sortField()) {
            case "requestedAt" -> PAYMENTS_CREDIT_REFUND_REQUEST.REQUESTED_AT;
            case "amount" -> PAYMENTS_CREDIT_REFUND_REQUEST.AMOUNT;
            default -> throw new IllegalArgumentException("unknown sort field");
        };
        return page.ascending() ? field.asc() : field.desc();
    }

    private static List<OrderField<?>> orders(PageRequest page) {
        List<OrderField<?>> fields = new ArrayList<>();
        if (page.sortField().equals("amount")) {
            fields.add(PAYMENTS_CREDIT_REFUND_REQUEST.CURRENCY.asc());
        }
        fields.add(order(page));
        fields.add(PAYMENTS_CREDIT_REFUND_REQUEST.ID.asc());
        return fields;
    }

    private static CreditRefundRequest toRequest(Record row) {
        Money amount = MoneyColumns.toMoney(row.get(PAYMENTS_CREDIT_REFUND_REQUEST.AMOUNT),
                row.get(PAYMENTS_CREDIT_REFUND_REQUEST.CURRENCY));
        return new CreditRefundRequest(row.get(PAYMENTS_CREDIT_REFUND_REQUEST.ID),
                row.get(PAYMENTS_CREDIT_REFUND_REQUEST.STUDENT_ID), row.get(PAYMENTS_CREDIT_REFUND_REQUEST.GUARDIAN_ID),
                PaymentMethod.valueOf(row.get(PAYMENTS_CREDIT_REFUND_REQUEST.METHOD)), amount,
                RefundReason.of(row.get(PAYMENTS_CREDIT_REFUND_REQUEST.REASON)),
                row.get(PAYMENTS_CREDIT_REFUND_REQUEST.REQUESTED_BY),
                PaymentsWrites.fromDatabase(row.get(PAYMENTS_CREDIT_REFUND_REQUEST.REQUESTED_AT)),
                row.get(PAYMENTS_CREDIT_REFUND_REQUEST.REQUEST_KEY),
                row.get(PAYMENTS_CREDIT_REFUND_REQUEST.REQUEST_HASH).strip());
    }

    private static CreditRefundDecision toDecision(Record row) {
        String reason = row.get(PAYMENTS_CREDIT_REFUND_DECISION.REASON);
        return new CreditRefundDecision(row.get(PAYMENTS_CREDIT_REFUND_DECISION.ID),
                row.get(PAYMENTS_CREDIT_REFUND_DECISION.REQUEST_ID),
                RefundDecisionKind.valueOf(row.get(PAYMENTS_CREDIT_REFUND_DECISION.DECISION)),
                reason == null ? null : RefundReason.of(reason), row.get(PAYMENTS_CREDIT_REFUND_DECISION.DECIDED_BY),
                PaymentsWrites.fromDatabase(row.get(PAYMENTS_CREDIT_REFUND_DECISION.DECIDED_AT)),
                row.get(PAYMENTS_CREDIT_REFUND_DECISION.REQUEST_KEY),
                row.get(PAYMENTS_CREDIT_REFUND_DECISION.REQUEST_HASH).strip());
    }

    private static CreditRefundCancellation toCancellation(Record row) {
        return new CreditRefundCancellation(row.get(PAYMENTS_CREDIT_REFUND_CANCELLATION.ID),
                row.get(PAYMENTS_CREDIT_REFUND_CANCELLATION.REQUEST_ID),
                RefundReason.of(row.get(PAYMENTS_CREDIT_REFUND_CANCELLATION.REASON)),
                row.get(PAYMENTS_CREDIT_REFUND_CANCELLATION.CANCELLED_BY),
                PaymentsWrites.fromDatabase(row.get(PAYMENTS_CREDIT_REFUND_CANCELLATION.CANCELLED_AT)),
                row.get(PAYMENTS_CREDIT_REFUND_CANCELLATION.REQUEST_KEY),
                row.get(PAYMENTS_CREDIT_REFUND_CANCELLATION.REQUEST_HASH).strip());
    }

    private static CreditRefundDelivery toDelivery(Record row) {
        String bank = row.get(PAYMENTS_CREDIT_REFUND_DELIVERY.BANK_NAME);
        TransferReference transfer = bank == null ? null
                : TransferReference.of(row.get(PAYMENTS_CREDIT_REFUND_DELIVERY.BANK_REFERENCE), bank);
        return new CreditRefundDelivery(row.get(PAYMENTS_CREDIT_REFUND_DELIVERY.ID),
                row.get(PAYMENTS_CREDIT_REFUND_DELIVERY.REQUEST_ID),
                row.get(PAYMENTS_CREDIT_REFUND_DELIVERY.LEDGER_TRANSACTION_ID),
                row.get(PAYMENTS_CREDIT_REFUND_DELIVERY.CASH_SESSION_ID),
                row.get(PAYMENTS_CREDIT_REFUND_DELIVERY.CASH_MOVEMENT_ID), transfer,
                row.get(PAYMENTS_CREDIT_REFUND_DELIVERY.DELIVERED_BY),
                PaymentsWrites.fromDatabase(row.get(PAYMENTS_CREDIT_REFUND_DELIVERY.DELIVERED_AT)),
                row.get(PAYMENTS_CREDIT_REFUND_DELIVERY.REQUEST_KEY),
                row.get(PAYMENTS_CREDIT_REFUND_DELIVERY.REQUEST_HASH).strip());
    }
}
