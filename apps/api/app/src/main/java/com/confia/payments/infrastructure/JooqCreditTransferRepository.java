package com.confia.payments.infrastructure;

import static confia.generated.jooq.tables.PaymentsCreditTransferDecision.PAYMENTS_CREDIT_TRANSFER_DECISION;
import static confia.generated.jooq.tables.PaymentsCreditTransferLine.PAYMENTS_CREDIT_TRANSFER_LINE;
import static confia.generated.jooq.tables.PaymentsCreditTransferRequest.PAYMENTS_CREDIT_TRANSFER_REQUEST;
import static confia.generated.jooq.tables.PaymentsPaymentAllocation.PAYMENTS_PAYMENT_ALLOCATION;

import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import com.confia.payments.application.CreditTransferRepository;
import com.confia.payments.application.Page;
import com.confia.payments.application.PageRequest;
import com.confia.payments.application.RequestKeyTakenException;
import com.confia.payments.application.TransferFilter;
import com.confia.payments.domain.CreditTransferAlreadyDecidedException;
import com.confia.payments.domain.CreditTransferDecision;
import com.confia.payments.domain.CreditTransferLine;
import com.confia.payments.domain.CreditTransferRequest;
import com.confia.payments.domain.TransferDecisionKind;
import com.confia.payments.domain.TransferReason;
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

/**
 * The jOOQ adapter of {@link CreditTransferRepository} over {@code payments_credit_transfer_request}, {@code
 * payments_credit_transfer_decision} and {@code payments_credit_transfer_line}, reading {@code payments_payment_allocation} of the
 * same module for the pairs of an approval. It inserts and reads: no statement here updates or deletes anything, and the database
 * refuses them to every role. Amounts go through {@link MoneyColumns} and nowhere else.
 *
 * <p>A write the database refuses becomes a domain error by the {@code SQLState} and the name of the constraint the server reports,
 * never by message text: the second use of a key and the second decision on a request. Every other failure is rethrown untouched, so
 * it reaches the translator of the edge as an internal error and its message never reaches a client.
 */
public final class JooqCreditTransferRepository implements CreditTransferRepository {

    private static final String UNIQUE_VIOLATION = "23505";
    private static final String REQUEST_KEY_INDEX = "payments_credit_transfer_request_key_uq";
    private static final String DECISION_KEY_INDEX = "payments_credit_transfer_decision_key_uq";
    private static final String DECISION_REQUEST_INDEX = "payments_credit_transfer_decision_request_uq";

    private final DSLContext dsl;

    public JooqCreditTransferRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public void insertRequest(InstitutionId institution, CreditTransferRequest request) {
        try {
            dsl.insertInto(PAYMENTS_CREDIT_TRANSFER_REQUEST)
                    .set(PAYMENTS_CREDIT_TRANSFER_REQUEST.INSTITUTION_ID, institution.value())
                    .set(PAYMENTS_CREDIT_TRANSFER_REQUEST.ID, request.id())
                    .set(PAYMENTS_CREDIT_TRANSFER_REQUEST.FROM_STUDENT_ID, request.fromStudentId())
                    .set(PAYMENTS_CREDIT_TRANSFER_REQUEST.TO_STUDENT_ID, request.toStudentId())
                    .set(PAYMENTS_CREDIT_TRANSFER_REQUEST.CURRENCY, MoneyColumns.currencyColumn(request.amount()))
                    .set(PAYMENTS_CREDIT_TRANSFER_REQUEST.AMOUNT, MoneyColumns.amountColumn(request.amount()))
                    .set(PAYMENTS_CREDIT_TRANSFER_REQUEST.REASON, request.reason().text())
                    .set(PAYMENTS_CREDIT_TRANSFER_REQUEST.REQUESTED_BY, request.requestedBy())
                    .set(PAYMENTS_CREDIT_TRANSFER_REQUEST.REQUESTED_AT, PaymentsWrites.toDatabase(request.requestedAt()))
                    .set(PAYMENTS_CREDIT_TRANSFER_REQUEST.REQUEST_KEY, request.requestKey())
                    .set(PAYMENTS_CREDIT_TRANSFER_REQUEST.REQUEST_HASH, request.requestHash())
                    .execute();
        } catch (DataAccessException e) {
            if (REQUEST_KEY_INDEX.equals(PaymentsWrites.violatedConstraint(e, UNIQUE_VIOLATION))) {
                throw new RequestKeyTakenException();
            }
            throw e;
        }
    }

    @Override
    public Optional<CreditTransferRequest> findRequest(InstitutionId institution, UUID requestId) {
        return dsl.selectFrom(PAYMENTS_CREDIT_TRANSFER_REQUEST)
                .where(PAYMENTS_CREDIT_TRANSFER_REQUEST.INSTITUTION_ID.eq(institution.value()))
                .and(PAYMENTS_CREDIT_TRANSFER_REQUEST.ID.eq(requestId))
                .fetchOptional(JooqCreditTransferRepository::toRequest);
    }

    @Override
    public Optional<CreditTransferRequest> findRequestByKey(InstitutionId institution, String requestKey) {
        return dsl.selectFrom(PAYMENTS_CREDIT_TRANSFER_REQUEST)
                .where(PAYMENTS_CREDIT_TRANSFER_REQUEST.INSTITUTION_ID.eq(institution.value()))
                .and(PAYMENTS_CREDIT_TRANSFER_REQUEST.REQUEST_KEY.eq(requestKey))
                .fetchOptional(JooqCreditTransferRepository::toRequest);
    }

    @Override
    public void insertDecision(InstitutionId institution, CreditTransferDecision decision) {
        try {
            dsl.insertInto(PAYMENTS_CREDIT_TRANSFER_DECISION)
                    .set(PAYMENTS_CREDIT_TRANSFER_DECISION.INSTITUTION_ID, institution.value())
                    .set(PAYMENTS_CREDIT_TRANSFER_DECISION.ID, decision.id())
                    .set(PAYMENTS_CREDIT_TRANSFER_DECISION.REQUEST_ID, decision.requestId())
                    .set(PAYMENTS_CREDIT_TRANSFER_DECISION.DECISION, decision.kind().name())
                    .set(PAYMENTS_CREDIT_TRANSFER_DECISION.REASON, decision.reason() == null ? null : decision.reason().text())
                    .set(PAYMENTS_CREDIT_TRANSFER_DECISION.LEDGER_TRANSACTION_ID, decision.ledgerTransactionId())
                    .set(PAYMENTS_CREDIT_TRANSFER_DECISION.DECIDED_BY, decision.decidedBy())
                    .set(PAYMENTS_CREDIT_TRANSFER_DECISION.DECIDED_AT, PaymentsWrites.toDatabase(decision.decidedAt()))
                    .set(PAYMENTS_CREDIT_TRANSFER_DECISION.REQUEST_KEY, decision.requestKey())
                    .set(PAYMENTS_CREDIT_TRANSFER_DECISION.REQUEST_HASH, decision.requestHash())
                    .execute();
        } catch (DataAccessException e) {
            String index = PaymentsWrites.violatedConstraint(e, UNIQUE_VIOLATION);
            if (DECISION_KEY_INDEX.equals(index)) {
                throw new RequestKeyTakenException();
            }
            if (DECISION_REQUEST_INDEX.equals(index)) {
                throw new CreditTransferAlreadyDecidedException();
            }
            throw e;
        }
    }

    @Override
    public Optional<CreditTransferDecision> findDecision(InstitutionId institution, UUID requestId) {
        return dsl.selectFrom(PAYMENTS_CREDIT_TRANSFER_DECISION)
                .where(PAYMENTS_CREDIT_TRANSFER_DECISION.INSTITUTION_ID.eq(institution.value()))
                .and(PAYMENTS_CREDIT_TRANSFER_DECISION.REQUEST_ID.eq(requestId))
                .fetchOptional(JooqCreditTransferRepository::toDecision);
    }

    @Override
    public Optional<CreditTransferDecision> findDecisionByKey(InstitutionId institution, String requestKey) {
        return dsl.selectFrom(PAYMENTS_CREDIT_TRANSFER_DECISION)
                .where(PAYMENTS_CREDIT_TRANSFER_DECISION.INSTITUTION_ID.eq(institution.value()))
                .and(PAYMENTS_CREDIT_TRANSFER_DECISION.REQUEST_KEY.eq(requestKey))
                .fetchOptional(JooqCreditTransferRepository::toDecision);
    }

    @Override
    public void link(InstitutionId institution, UUID decisionId, UUID allocationId, int position) {
        dsl.insertInto(PAYMENTS_CREDIT_TRANSFER_LINE)
                .set(PAYMENTS_CREDIT_TRANSFER_LINE.INSTITUTION_ID, institution.value())
                .set(PAYMENTS_CREDIT_TRANSFER_LINE.DECISION_ID, decisionId)
                .set(PAYMENTS_CREDIT_TRANSFER_LINE.ALLOCATION_ID, allocationId)
                .set(PAYMENTS_CREDIT_TRANSFER_LINE.POSITION, position)
                .execute();
    }

    @Override
    public Map<UUID, List<CreditTransferLine>> linesOf(InstitutionId institution, Collection<UUID> decisionIds) {
        Map<UUID, List<CreditTransferLine>> lines = new HashMap<>();
        if (decisionIds.isEmpty()) {
            return lines;
        }
        dsl.select(PAYMENTS_CREDIT_TRANSFER_LINE.DECISION_ID, PAYMENTS_PAYMENT_ALLOCATION.ID, PAYMENTS_PAYMENT_ALLOCATION.PAYMENT_ID,
                        PAYMENTS_PAYMENT_ALLOCATION.CHARGE_ID, PAYMENTS_PAYMENT_ALLOCATION.AMOUNT,
                        PAYMENTS_PAYMENT_ALLOCATION.CURRENCY)
                .from(PAYMENTS_CREDIT_TRANSFER_LINE)
                .join(PAYMENTS_PAYMENT_ALLOCATION)
                .on(PAYMENTS_PAYMENT_ALLOCATION.INSTITUTION_ID.eq(PAYMENTS_CREDIT_TRANSFER_LINE.INSTITUTION_ID))
                .and(PAYMENTS_PAYMENT_ALLOCATION.ID.eq(PAYMENTS_CREDIT_TRANSFER_LINE.ALLOCATION_ID))
                .where(PAYMENTS_CREDIT_TRANSFER_LINE.INSTITUTION_ID.eq(institution.value()))
                .and(PAYMENTS_CREDIT_TRANSFER_LINE.DECISION_ID.in(decisionIds))
                .orderBy(PAYMENTS_CREDIT_TRANSFER_LINE.DECISION_ID.asc(), PAYMENTS_CREDIT_TRANSFER_LINE.POSITION.asc())
                .forEach(row -> lines.computeIfAbsent(row.get(PAYMENTS_CREDIT_TRANSFER_LINE.DECISION_ID), id -> new ArrayList<>())
                        .add(new CreditTransferLine(row.get(PAYMENTS_PAYMENT_ALLOCATION.ID),
                                row.get(PAYMENTS_PAYMENT_ALLOCATION.PAYMENT_ID), row.get(PAYMENTS_PAYMENT_ALLOCATION.CHARGE_ID),
                                MoneyColumns.toMoney(row.get(PAYMENTS_PAYMENT_ALLOCATION.AMOUNT),
                                        row.get(PAYMENTS_PAYMENT_ALLOCATION.CURRENCY)))));
        return lines;
    }

    @Override
    public Optional<TransferFile> find(InstitutionId institution, UUID requestId) {
        return findRequest(institution, requestId)
                .map(request -> new TransferFile(request, findDecision(institution, requestId).orElse(null)));
    }

    @Override
    public Page<TransferFile> list(InstitutionId institution, TransferFilter filter, PageRequest page, Instant now) {
        Condition where = PAYMENTS_CREDIT_TRANSFER_REQUEST.INSTITUTION_ID.eq(institution.value());
        if (filter.studentId() != null) {
            where = where.and(PAYMENTS_CREDIT_TRANSFER_REQUEST.FROM_STUDENT_ID.eq(filter.studentId())
                    .or(PAYMENTS_CREDIT_TRANSFER_REQUEST.TO_STUDENT_ID.eq(filter.studentId())));
        }
        // A request nobody decided is pending until 72 hours have passed: it is expired when it was made before now minus 72 hours.
        var cutoff = PaymentsWrites.toDatabase(now.minus(Duration.ofHours(72)));
        if (filter.statusOrNull() != null) {
            where = where.and(switch (filter.statusOrNull()) {
                case PENDING -> PAYMENTS_CREDIT_TRANSFER_DECISION.ID.isNull()
                        .and(PAYMENTS_CREDIT_TRANSFER_REQUEST.REQUESTED_AT.ge(cutoff));
                case EXPIRED -> PAYMENTS_CREDIT_TRANSFER_DECISION.ID.isNull()
                        .and(PAYMENTS_CREDIT_TRANSFER_REQUEST.REQUESTED_AT.lt(cutoff));
                case APPROVED -> PAYMENTS_CREDIT_TRANSFER_DECISION.DECISION.eq(TransferDecisionKind.APPROVED.name());
                case REJECTED -> PAYMENTS_CREDIT_TRANSFER_DECISION.DECISION.eq(TransferDecisionKind.REJECTED.name());
            });
        }
        long total = dsl.selectCount().from(PAYMENTS_CREDIT_TRANSFER_REQUEST)
                .leftJoin(PAYMENTS_CREDIT_TRANSFER_DECISION)
                .on(PAYMENTS_CREDIT_TRANSFER_DECISION.INSTITUTION_ID.eq(PAYMENTS_CREDIT_TRANSFER_REQUEST.INSTITUTION_ID))
                .and(PAYMENTS_CREDIT_TRANSFER_DECISION.REQUEST_ID.eq(PAYMENTS_CREDIT_TRANSFER_REQUEST.ID))
                .where(where).fetchOne(0, long.class);
        List<Field<?>> columns = new ArrayList<>(List.of(PAYMENTS_CREDIT_TRANSFER_REQUEST.fields()));
        columns.addAll(List.of(PAYMENTS_CREDIT_TRANSFER_DECISION.fields()));
        List<TransferFile> files = dsl.select(columns)
                .from(PAYMENTS_CREDIT_TRANSFER_REQUEST)
                .leftJoin(PAYMENTS_CREDIT_TRANSFER_DECISION)
                .on(PAYMENTS_CREDIT_TRANSFER_DECISION.INSTITUTION_ID.eq(PAYMENTS_CREDIT_TRANSFER_REQUEST.INSTITUTION_ID))
                .and(PAYMENTS_CREDIT_TRANSFER_DECISION.REQUEST_ID.eq(PAYMENTS_CREDIT_TRANSFER_REQUEST.ID))
                .where(where)
                .orderBy(orders(page))
                .limit(page.size()).offset(page.offset())
                .fetch(row -> new TransferFile(toRequest(row.into(PAYMENTS_CREDIT_TRANSFER_REQUEST)),
                        row.get(PAYMENTS_CREDIT_TRANSFER_DECISION.ID) == null ? null
                                : toDecision(row.into(PAYMENTS_CREDIT_TRANSFER_DECISION))));
        return new Page<>(files, total, page.page(), page.size());
    }

    @Override
    public boolean paymentHasTransfers(InstitutionId institution, UUID paymentId) {
        return dsl.fetchExists(dsl.selectOne().from(PAYMENTS_CREDIT_TRANSFER_LINE)
                .join(PAYMENTS_PAYMENT_ALLOCATION)
                .on(PAYMENTS_PAYMENT_ALLOCATION.INSTITUTION_ID.eq(PAYMENTS_CREDIT_TRANSFER_LINE.INSTITUTION_ID))
                .and(PAYMENTS_PAYMENT_ALLOCATION.ID.eq(PAYMENTS_CREDIT_TRANSFER_LINE.ALLOCATION_ID))
                .where(PAYMENTS_CREDIT_TRANSFER_LINE.INSTITUTION_ID.eq(institution.value()))
                .and(PAYMENTS_PAYMENT_ALLOCATION.PAYMENT_ID.eq(paymentId)));
    }

    /** The sort field was checked against {@code TransferFilter.SORT_FIELDS} by the request; anything else is a defect. */
    private static OrderField<?> order(PageRequest page) {
        var field = switch (page.sortField()) {
            case "requestedAt" -> PAYMENTS_CREDIT_TRANSFER_REQUEST.REQUESTED_AT;
            case "amount" -> PAYMENTS_CREDIT_TRANSFER_REQUEST.AMOUNT;
            default -> throw new IllegalArgumentException("unknown sort field");
        };
        return page.ascending() ? field.asc() : field.desc();
    }

    private static List<OrderField<?>> orders(PageRequest page) {
        List<OrderField<?>> fields = new ArrayList<>();
        if (page.sortField().equals("amount")) {
            fields.add(PAYMENTS_CREDIT_TRANSFER_REQUEST.CURRENCY.asc());
        }
        fields.add(order(page));
        fields.add(PAYMENTS_CREDIT_TRANSFER_REQUEST.ID.asc());
        return fields;
    }

    private static CreditTransferRequest toRequest(Record row) {
        Money amount = MoneyColumns.toMoney(row.get(PAYMENTS_CREDIT_TRANSFER_REQUEST.AMOUNT),
                row.get(PAYMENTS_CREDIT_TRANSFER_REQUEST.CURRENCY));
        return new CreditTransferRequest(row.get(PAYMENTS_CREDIT_TRANSFER_REQUEST.ID),
                row.get(PAYMENTS_CREDIT_TRANSFER_REQUEST.FROM_STUDENT_ID), row.get(PAYMENTS_CREDIT_TRANSFER_REQUEST.TO_STUDENT_ID),
                amount, TransferReason.of(row.get(PAYMENTS_CREDIT_TRANSFER_REQUEST.REASON)),
                row.get(PAYMENTS_CREDIT_TRANSFER_REQUEST.REQUESTED_BY),
                PaymentsWrites.fromDatabase(row.get(PAYMENTS_CREDIT_TRANSFER_REQUEST.REQUESTED_AT)),
                row.get(PAYMENTS_CREDIT_TRANSFER_REQUEST.REQUEST_KEY),
                row.get(PAYMENTS_CREDIT_TRANSFER_REQUEST.REQUEST_HASH).strip());
    }

    private static CreditTransferDecision toDecision(Record row) {
        String reason = row.get(PAYMENTS_CREDIT_TRANSFER_DECISION.REASON);
        return new CreditTransferDecision(row.get(PAYMENTS_CREDIT_TRANSFER_DECISION.ID),
                row.get(PAYMENTS_CREDIT_TRANSFER_DECISION.REQUEST_ID),
                TransferDecisionKind.valueOf(row.get(PAYMENTS_CREDIT_TRANSFER_DECISION.DECISION)),
                reason == null ? null : TransferReason.of(reason),
                row.get(PAYMENTS_CREDIT_TRANSFER_DECISION.LEDGER_TRANSACTION_ID),
                row.get(PAYMENTS_CREDIT_TRANSFER_DECISION.DECIDED_BY),
                PaymentsWrites.fromDatabase(row.get(PAYMENTS_CREDIT_TRANSFER_DECISION.DECIDED_AT)),
                row.get(PAYMENTS_CREDIT_TRANSFER_DECISION.REQUEST_KEY),
                row.get(PAYMENTS_CREDIT_TRANSFER_DECISION.REQUEST_HASH).strip());
    }
}
