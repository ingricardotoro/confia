package com.confia.invoicing.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.confia.invoicing.InvoicingFixture;
import com.confia.invoicing.infrastructure.JooqSequenceContinuityRepository;
import java.sql.SQLException;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jooq.DSLContext;
import org.jooq.ExecuteContext;
import org.jooq.ExecuteListener;
import org.jooq.impl.DSL;
import org.junit.jupiter.api.Test;

/**
 * The sequence continuity report while an invoice is issued between two of its statements: list and detail read one snapshot,
 * so the documents always match the counter (from the independent verification of the continuity slice).
 */
class SequenceContinuityRaceIT extends InvoicingFixture {

    private InvoiceView issue(Pay pay, UUID payment) {
        return issueInvoice().issue(pay.cashier(), request(), "inv-" + UUID.randomUUID(), payment, EST, POINT);
    }

    private InvoiceView invoiceOf(Pay pay, int student) {
        return issue(pay, cashPaymentOf(pay, student, "1650.00").id());
    }

    private UUID invoiceRange(Pay pay) throws SQLException {
        return UUID.fromString(text(pay, "select id from invoicing_cai_range where institution_id = ? and document_type = 'invoice' "
                + "order by range_from limit 1", pay.institution()));
    }

    private static RangeContinuityView rowOf(Page<RangeContinuityView> page, UUID range) {
        return page.items().stream().filter(found -> found.id().equals(range)).findFirst().orElseThrow();
    }

    /** A view whose repository runs {@code between} on another thread right after its first plain read of the ranges. */
    private ViewSequenceContinuity racing(Runnable between, AtomicBoolean fired) {
        ExecutorService other = Executors.newSingleThreadExecutor();
        ExecuteListener listener = new ExecuteListener() {
            @Override
            public void executeEnd(ExecuteContext ctx) {
                String sql = ctx.sql();
                if (sql != null && sql.contains("invoicing_cai_range") && !sql.contains("invoicing_fiscal_document")
                        && !sql.contains("count(") && fired.compareAndSet(false, true)) {
                    try {
                        other.submit(between).get(60, TimeUnit.SECONDS);
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                }
            }
        };
        DSLContext racingDsl = DSL.using(dsl.configuration().deriveAppending(listener));
        return new ViewSequenceContinuity(transactionRunner(), new JooqSequenceContinuityRepository(racingDsl), NOW);
    }

    @Test
    void listReadWhileAnInvoiceIsIssuedStaysConsistent() throws SQLException {
        Pay pay = seedInvoicing(3);
        invoiceOf(pay, 0);
        invoiceOf(pay, 1);
        UUID payment = cashPaymentOf(pay, 2, "1650.00").id();
        UUID range = invoiceRange(pay);
        AtomicBoolean fired = new AtomicBoolean();

        RangeContinuityView row = rowOf(racing(() -> issue(pay, payment), fired)
                .list(pay.accountant(), request(), 0, 200, null, null, null), range);

        assertThat(fired).isTrue();
        assertThat(row.issued()).as("one snapshot: documents match the counter").isEqualTo(row.currentNumber());
        assertThat(row.unjustifiedGaps()).isZero();
        assertThat(row.documentsBeyondCounter()).isZero();
    }

    @Test
    void detailReadWhileAnInvoiceIsIssuedStaysConsistent() throws SQLException {
        Pay pay = seedInvoicing(3);
        invoiceOf(pay, 0);
        invoiceOf(pay, 1);
        UUID payment = cashPaymentOf(pay, 2, "1650.00").id();
        UUID range = invoiceRange(pay);
        AtomicBoolean fired = new AtomicBoolean();

        SequenceContinuityDetail detail = racing(() -> issue(pay, payment), fired)
                .get(pay.accountant(), request(), range, 0, 50, null);

        assertThat(fired).isTrue();
        assertThat(detail.range().issued()).isEqualTo(detail.range().currentNumber());
        assertThat(detail.range().hasIntegrityDefect()).isFalse();
    }
}
