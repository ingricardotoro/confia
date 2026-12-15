package com.confia.payments.infrastructure;

import static confia.generated.jooq.tables.PaymentsCreditApplication.PAYMENTS_CREDIT_APPLICATION;
import static confia.generated.jooq.tables.PaymentsCreditApplicationLine.PAYMENTS_CREDIT_APPLICATION_LINE;
import static confia.generated.jooq.tables.PaymentsCreditRefundCancellation.PAYMENTS_CREDIT_REFUND_CANCELLATION;
import static confia.generated.jooq.tables.PaymentsCreditRefundDecision.PAYMENTS_CREDIT_REFUND_DECISION;
import static confia.generated.jooq.tables.PaymentsCreditRefundLine.PAYMENTS_CREDIT_REFUND_LINE;
import static confia.generated.jooq.tables.PaymentsPayment.PAYMENTS_PAYMENT;
import static confia.generated.jooq.tables.PaymentsPaymentAllocation.PAYMENTS_PAYMENT_ALLOCATION;

import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import com.confia.payments.application.CreditApplicationRepository;
import com.confia.payments.application.Page;
import com.confia.payments.application.PageRequest;
import com.confia.payments.application.RequestKeyTakenException;
import com.confia.payments.domain.CreditApplication;
import com.confia.payments.domain.CreditSource;
import com.confia.payments.domain.PaymentStatus;
import com.confia.shared.infrastructure.money.MoneyColumns;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jooq.DSLContext;
import org.jooq.OrderField;
import org.jooq.Record;
import org.jooq.exception.DataAccessException;
import org.jooq.impl.DSL;

/**
 * The jOOQ adapter of {@link CreditApplicationRepository} over {@code payments_credit_application} and {@code
 * payments_credit_application_line}, reading {@code payments_payment} and {@code payments_payment_allocation} of the same module for
 * the credit of a payment. It inserts and reads: no statement here updates or deletes anything, and the database refuses them to
 * every role. The sums are made by the database over exact numerics and amounts go through {@link MoneyColumns} and nowhere else.
 * The loss of a race on a key becomes a domain signal by the {@code SQLState} and the constraint name the server reports, never by
 * message text; every other failure is rethrown untouched.
 */
public final class JooqCreditApplicationRepository implements CreditApplicationRepository {

    private static final String UNIQUE_VIOLATION = "23505";
    private static final String KEY_INDEX = "payments_credit_application_key_uq";

    private final DSLContext dsl;

    public JooqCreditApplicationRepository(DSLContext dsl) {
        this.dsl = dsl;
    }

    @Override
    public List<CreditSource> creditSources(InstitutionId institution, UUID studentId) {
        List<? extends Record> payments = dsl.select(PAYMENTS_PAYMENT.ID, PAYMENTS_PAYMENT.RECEIVED_ON, PAYMENTS_PAYMENT.REGISTERED_AT,
                        PAYMENTS_PAYMENT.AMOUNT, PAYMENTS_PAYMENT.CURRENCY)
                .from(PAYMENTS_PAYMENT)
                .where(PAYMENTS_PAYMENT.INSTITUTION_ID.eq(institution.value()))
                .and(PAYMENTS_PAYMENT.STUDENT_ID.eq(studentId))
                .and(PAYMENTS_PAYMENT.STATUS.eq(PaymentStatus.CONFIRMED.code()))
                .fetch();
        if (payments.isEmpty()) {
            return List.of();
        }
        List<UUID> ids = payments.stream().map(row -> row.get(PAYMENTS_PAYMENT.ID)).toList();
        var total = DSL.sum(PAYMENTS_PAYMENT_ALLOCATION.AMOUNT);
        Map<UUID, BigDecimal> allocated = new HashMap<>();
        dsl.select(PAYMENTS_PAYMENT_ALLOCATION.PAYMENT_ID, total)
                .from(PAYMENTS_PAYMENT_ALLOCATION)
                .where(PAYMENTS_PAYMENT_ALLOCATION.INSTITUTION_ID.eq(institution.value()))
                .and(PAYMENTS_PAYMENT_ALLOCATION.PAYMENT_ID.in(ids))
                .groupBy(PAYMENTS_PAYMENT_ALLOCATION.PAYMENT_ID)
                .forEach(row -> allocated.put(row.get(PAYMENTS_PAYMENT_ALLOCATION.PAYMENT_ID), row.get(total)));
        // What the refunds approved and not cancelled hold of each payment (docs/cortes/payments-credit-refund.md): not available again.
        var held = DSL.sum(PAYMENTS_CREDIT_REFUND_LINE.AMOUNT);
        Map<UUID, BigDecimal> reserved = new HashMap<>();
        dsl.select(PAYMENTS_CREDIT_REFUND_LINE.PAYMENT_ID, held)
                .from(PAYMENTS_CREDIT_REFUND_LINE)
                .join(PAYMENTS_CREDIT_REFUND_DECISION)
                .on(PAYMENTS_CREDIT_REFUND_DECISION.INSTITUTION_ID.eq(PAYMENTS_CREDIT_REFUND_LINE.INSTITUTION_ID))
                .and(PAYMENTS_CREDIT_REFUND_DECISION.ID.eq(PAYMENTS_CREDIT_REFUND_LINE.DECISION_ID))
                .where(PAYMENTS_CREDIT_REFUND_LINE.INSTITUTION_ID.eq(institution.value()))
                .and(PAYMENTS_CREDIT_REFUND_LINE.PAYMENT_ID.in(ids))
                .andNotExists(DSL.selectOne().from(PAYMENTS_CREDIT_REFUND_CANCELLATION)
                        .where(PAYMENTS_CREDIT_REFUND_CANCELLATION.INSTITUTION_ID
                                .eq(PAYMENTS_CREDIT_REFUND_DECISION.INSTITUTION_ID))
                        .and(PAYMENTS_CREDIT_REFUND_CANCELLATION.REQUEST_ID.eq(PAYMENTS_CREDIT_REFUND_DECISION.REQUEST_ID)))
                .groupBy(PAYMENTS_CREDIT_REFUND_LINE.PAYMENT_ID)
                .forEach(row -> reserved.put(row.get(PAYMENTS_CREDIT_REFUND_LINE.PAYMENT_ID), row.get(held)));
        Map<UUID, Set<UUID>> served = new HashMap<>();
        dsl.select(PAYMENTS_PAYMENT_ALLOCATION.PAYMENT_ID, PAYMENTS_PAYMENT_ALLOCATION.CHARGE_ID)
                .from(PAYMENTS_PAYMENT_ALLOCATION)
                .where(PAYMENTS_PAYMENT_ALLOCATION.INSTITUTION_ID.eq(institution.value()))
                .and(PAYMENTS_PAYMENT_ALLOCATION.PAYMENT_ID.in(ids))
                .forEach(row -> served.computeIfAbsent(row.get(PAYMENTS_PAYMENT_ALLOCATION.PAYMENT_ID), id -> new HashSet<>())
                        .add(row.get(PAYMENTS_PAYMENT_ALLOCATION.CHARGE_ID)));
        List<CreditSource> sources = new ArrayList<>();
        for (Record row : payments) {
            UUID id = row.get(PAYMENTS_PAYMENT.ID);
            String currency = row.get(PAYMENTS_PAYMENT.CURRENCY);
            sources.add(new CreditSource(id, row.get(PAYMENTS_PAYMENT.RECEIVED_ON),
                    PaymentsWrites.fromDatabase(row.get(PAYMENTS_PAYMENT.REGISTERED_AT)),
                    MoneyColumns.toMoney(row.get(PAYMENTS_PAYMENT.AMOUNT), currency),
                    MoneyColumns.toMoney(allocated.getOrDefault(id, BigDecimal.ZERO), currency),
                    MoneyColumns.toMoney(reserved.getOrDefault(id, BigDecimal.ZERO), currency),
                    served.getOrDefault(id, Set.of())));
        }
        return sources;
    }

    @Override
    public void insert(InstitutionId institution, CreditApplication application) {
        try {
            dsl.insertInto(PAYMENTS_CREDIT_APPLICATION)
                    .set(PAYMENTS_CREDIT_APPLICATION.INSTITUTION_ID, institution.value())
                    .set(PAYMENTS_CREDIT_APPLICATION.ID, application.id())
                    .set(PAYMENTS_CREDIT_APPLICATION.STUDENT_ID, application.studentId())
                    .set(PAYMENTS_CREDIT_APPLICATION.CURRENCY, MoneyColumns.currencyColumn(application.amount()))
                    .set(PAYMENTS_CREDIT_APPLICATION.AMOUNT, MoneyColumns.amountColumn(application.amount()))
                    .set(PAYMENTS_CREDIT_APPLICATION.APPLIED_BY, application.appliedBy())
                    .set(PAYMENTS_CREDIT_APPLICATION.APPLIED_AT, PaymentsWrites.toDatabase(application.appliedAt()))
                    .set(PAYMENTS_CREDIT_APPLICATION.REQUEST_KEY, application.requestKey())
                    .set(PAYMENTS_CREDIT_APPLICATION.REQUEST_HASH, application.requestHash())
                    .execute();
        } catch (DataAccessException e) {
            if (KEY_INDEX.equals(PaymentsWrites.violatedConstraint(e, UNIQUE_VIOLATION))) {
                throw new RequestKeyTakenException();
            }
            throw e;
        }
    }

    @Override
    public void link(InstitutionId institution, UUID applicationId, UUID allocationId, int position) {
        dsl.insertInto(PAYMENTS_CREDIT_APPLICATION_LINE)
                .set(PAYMENTS_CREDIT_APPLICATION_LINE.INSTITUTION_ID, institution.value())
                .set(PAYMENTS_CREDIT_APPLICATION_LINE.APPLICATION_ID, applicationId)
                .set(PAYMENTS_CREDIT_APPLICATION_LINE.ALLOCATION_ID, allocationId)
                .set(PAYMENTS_CREDIT_APPLICATION_LINE.POSITION, position)
                .execute();
    }

    @Override
    public Optional<CreditApplication> findByKey(InstitutionId institution, String requestKey) {
        Optional<Record> header = dsl.selectFrom(PAYMENTS_CREDIT_APPLICATION)
                .where(PAYMENTS_CREDIT_APPLICATION.INSTITUTION_ID.eq(institution.value()))
                .and(PAYMENTS_CREDIT_APPLICATION.REQUEST_KEY.eq(requestKey))
                .fetchOptional().map(Record.class::cast);
        return header.map(row -> withLines(institution, List.of(row)).get(0));
    }

    @Override
    public Page<CreditApplication> list(InstitutionId institution, UUID studentId, PageRequest page) {
        var where = PAYMENTS_CREDIT_APPLICATION.INSTITUTION_ID.eq(institution.value())
                .and(PAYMENTS_CREDIT_APPLICATION.STUDENT_ID.eq(studentId));
        long total = dsl.selectCount().from(PAYMENTS_CREDIT_APPLICATION).where(where).fetchOne(0, long.class);
        List<Record> headers = new ArrayList<>(dsl.selectFrom(PAYMENTS_CREDIT_APPLICATION).where(where)
                .orderBy(order(page), PAYMENTS_CREDIT_APPLICATION.ID.asc())
                .limit(page.size()).offset(page.offset())
                .fetch());
        return new Page<>(withLines(institution, headers), total, page.page(), page.size());
    }

    /** The sort field was checked against {@link #SORT_FIELDS} by the request; anything else is a defect. */
    private static OrderField<?> order(PageRequest page) {
        var field = switch (page.sortField()) {
            case "appliedAt" -> PAYMENTS_CREDIT_APPLICATION.APPLIED_AT;
            case "amount" -> PAYMENTS_CREDIT_APPLICATION.AMOUNT;
            default -> throw new IllegalArgumentException("unknown sort field");
        };
        return page.ascending() ? field.asc() : field.desc();
    }

    /** The applications of these header rows with their lines, read in one query for the whole page, in the order of the rows. */
    private List<CreditApplication> withLines(InstitutionId institution, List<Record> headers) {
        if (headers.isEmpty()) {
            return List.of();
        }
        List<UUID> ids = headers.stream().map(row -> row.get(PAYMENTS_CREDIT_APPLICATION.ID)).toList();
        Map<UUID, List<CreditApplication.Line>> lines = new HashMap<>();
        dsl.select(PAYMENTS_CREDIT_APPLICATION_LINE.APPLICATION_ID, PAYMENTS_PAYMENT_ALLOCATION.ID,
                        PAYMENTS_PAYMENT_ALLOCATION.PAYMENT_ID, PAYMENTS_PAYMENT_ALLOCATION.CHARGE_ID,
                        PAYMENTS_PAYMENT_ALLOCATION.AMOUNT, PAYMENTS_PAYMENT_ALLOCATION.CURRENCY)
                .from(PAYMENTS_CREDIT_APPLICATION_LINE)
                .join(PAYMENTS_PAYMENT_ALLOCATION)
                .on(PAYMENTS_PAYMENT_ALLOCATION.INSTITUTION_ID.eq(PAYMENTS_CREDIT_APPLICATION_LINE.INSTITUTION_ID))
                .and(PAYMENTS_PAYMENT_ALLOCATION.ID.eq(PAYMENTS_CREDIT_APPLICATION_LINE.ALLOCATION_ID))
                .where(PAYMENTS_CREDIT_APPLICATION_LINE.INSTITUTION_ID.eq(institution.value()))
                .and(PAYMENTS_CREDIT_APPLICATION_LINE.APPLICATION_ID.in(ids))
                .orderBy(PAYMENTS_CREDIT_APPLICATION_LINE.APPLICATION_ID.asc(), PAYMENTS_CREDIT_APPLICATION_LINE.POSITION.asc())
                .forEach(row -> lines.computeIfAbsent(row.get(PAYMENTS_CREDIT_APPLICATION_LINE.APPLICATION_ID),
                        id -> new ArrayList<>())
                        .add(new CreditApplication.Line(row.get(PAYMENTS_PAYMENT_ALLOCATION.ID),
                                row.get(PAYMENTS_PAYMENT_ALLOCATION.PAYMENT_ID),
                                row.get(PAYMENTS_PAYMENT_ALLOCATION.CHARGE_ID),
                                MoneyColumns.toMoney(row.get(PAYMENTS_PAYMENT_ALLOCATION.AMOUNT),
                                        row.get(PAYMENTS_PAYMENT_ALLOCATION.CURRENCY)))));
        List<CreditApplication> applications = new ArrayList<>();
        for (Record row : headers) {
            UUID id = row.get(PAYMENTS_CREDIT_APPLICATION.ID);
            Money amount = MoneyColumns.toMoney(row.get(PAYMENTS_CREDIT_APPLICATION.AMOUNT),
                    row.get(PAYMENTS_CREDIT_APPLICATION.CURRENCY));
            applications.add(new CreditApplication(id, row.get(PAYMENTS_CREDIT_APPLICATION.STUDENT_ID), amount,
                    row.get(PAYMENTS_CREDIT_APPLICATION.APPLIED_BY),
                    PaymentsWrites.fromDatabase(row.get(PAYMENTS_CREDIT_APPLICATION.APPLIED_AT)),
                    row.get(PAYMENTS_CREDIT_APPLICATION.REQUEST_KEY), row.get(PAYMENTS_CREDIT_APPLICATION.REQUEST_HASH),
                    lines.getOrDefault(id, List.of())));
        }
        return applications;
    }
}
