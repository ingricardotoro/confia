package com.confia.invoicing.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.confia.invoicing.InvoicingFixture;
import com.confia.invoicing.domain.NumberInterval;
import com.confia.invoicing.infrastructure.JooqSequenceContinuityRepository;
import com.confia.kernel.InstitutionId;
import com.confia.support.SharedPostgresContainer;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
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
 * The sequence continuity report against impossible states seeded as the superuser, at its size bounds and as a pure read
 * (from the independent verification of the continuity slice).
 */
class SequenceContinuityBoundsIT extends InvoicingFixture {

    private static final String TEXT = "El nombre del receptor se digito mal en la factura";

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

    private RangeContinuityView row(Pay pay, UUID range) {
        return rowOf(viewSequenceContinuity().list(pay.accountant(), request(), 0, 200, null, null, null), range);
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
    void rowLevelSecurityHidesAnotherInstitutionEvenWhenTheQueryNamesIt() throws SQLException {
        Pay a = seedInvoicing(1);
        InvoiceView first = invoiceOf(a, 0);
        InvoiceVoidRequestView asked = requestInvoiceVoid().request(a.accountant(), request(), "ask-1", first.id(),
                "receiver_data_error", TEXT);
        decideInvoiceVoid().approve(a.administrator(), request(), "dec-1", asked.id());
        Pay b = seedInvoicing(1);
        UUID rangeOfA = invoiceRange(a);
        JooqSequenceContinuityRepository repo = new JooqSequenceContinuityRepository(dsl);
        InstitutionId ofA = new InstitutionId(a.institution());

        List<Long> seenUnderB = transactionRunner().executeReadOnly(b.accountant().securityContext(UUID.randomUUID().toString()),
                () -> List.of(
                        repo.list(ofA, PageRequest.of(0, 200, null, ViewSequenceContinuity.RANGE_SORT_FIELDS, "establishmentCode",
                                true), new ContinuityFilter(null, null, today())).total(),
                        repo.find(ofA, rangeOfA, today()).isPresent() ? 1L : 0L,
                        repo.voidedNumbers(ofA, rangeOfA, PageRequest.of(0, 50, null, ViewSequenceContinuity.VOIDED_SORT_FIELDS,
                                "sequenceNumber", true)).total()));

        assertThat(seenUnderB).containsExactly(0L, 0L, 0L);
        assertThat(row(a, rangeOfA).justifiedVoided()).as("A itself sees its void").isOne();
    }

    @Test
    void anActiveRangePastItsDeadlineIsFilteredAndShownAsExpiredWithItsRemainderUnused() throws SQLException {
        Pay pay = seedInvoicing(1);
        UUID late = activeRange(pay, EST, "003", 1, 100, today().minusDays(1));
        ViewSequenceContinuity view = viewSequenceContinuity();

        Page<RangeContinuityView> expired = view.list(pay.accountant(), request(), 0, 200, null, null, "expired");
        Page<RangeContinuityView> active = view.list(pay.accountant(), request(), 0, 200, null, null, "active");

        assertThat(expired.items()).extracting(RangeContinuityView::id).containsExactly(late);
        assertThat(expired.total()).isOne();
        assertThat(rowOf(expired, late).status()).isEqualTo("expired");
        assertThat(rowOf(expired, late).unusedNumbers()).isEqualTo(100);
        assertThat(rowOf(expired, late).availableNumbers()).isZero();
        assertThat(active.items()).extracting(RangeContinuityView::id).doesNotContain(late);
        assertThat(active.total()).isOne();
    }

    @Test
    void aDocumentBeyondTheCounterIsAnIntegrityDefectButNotAGap() throws SQLException {
        Pay pay = seedInvoicing(2);
        invoiceOf(pay, 0);
        invoiceOf(pay, 1);
        UUID range = invoiceRange(pay);
        seedAsSuperuser(1, "update invoicing_cai_range set current_number = 1 where institution_id = ? and id = ?",
                pay.institution(), range);

        RangeContinuityView row = row(pay, range);
        SequenceContinuityDetail detail = viewSequenceContinuity().get(pay.accountant(), request(), range, 0, 50, null);

        assertThat(row.documentsBeyondCounter()).isOne();
        assertThat(row.missingNumbers()).isZero();
        assertThat(row.unjustifiedGaps()).isZero();
        assertThat(row.hasIntegrityDefect()).isTrue();
        assertThat(detail.gapIntervals()).isEmpty();
    }

    @Test
    void moreThanTwoHundredIntervalsAreTruncatedAtTwoHundredInOrderWithExactFigures() throws SQLException {
        Pay pay = seedInvoicing(1);
        invoiceOf(pay, 0);
        UUID range = invoiceRange(pay);
        // Documents 1, 3, 5, ..., 501 and a counter at 502: 2, 4, ..., 500 and 502 have no document (251 intervals).
        seedAsSuperuser(250, "insert into invoicing_fiscal_document select (jsonb_populate_record(null::invoicing_fiscal_document, "
                + "to_jsonb(d) || jsonb_build_object('id', gen_random_uuid(), 'sequence_number', 2 * g + 1, 'payment_id', "
                + "gen_random_uuid(), 'request_key', gen_random_uuid()::text))).* from invoicing_fiscal_document d "
                + "cross join generate_series(1, 250) g where d.institution_id = ? and d.cai_range_id = ?", pay.institution(), range);
        seedAsSuperuser(1, "update invoicing_cai_range set current_number = 502 where institution_id = ? and id = ?",
                pay.institution(), range);

        SequenceContinuityDetail detail = viewSequenceContinuity().get(pay.accountant(), request(), range, 0, 50, null);

        assertThat(detail.range().issued()).isEqualTo(251);
        assertThat(detail.range().missingNumbers()).isEqualTo(251);
        assertThat(detail.gapIntervalsTruncated()).isTrue();
        assertThat(detail.gapIntervals()).hasSize(200);
        assertThat(detail.gapIntervals().get(0)).isEqualTo(NumberIntervalView.of(new NumberInterval(2, 2)));
        assertThat(detail.gapIntervals().get(199)).isEqualTo(NumberIntervalView.of(new NumberInterval(400, 400)));
    }

    @Test
    void aBillionJumpOfTheCounterStaysOneIntervalAndFast() throws SQLException {
        Pay pay = seedInvoicing(1);
        invoiceOf(pay, 0);
        UUID range = invoiceRange(pay);
        seedAsSuperuser(1, "update invoicing_cai_range set range_to = 2000000000, current_number = current_number + 1000000000 "
                + "where institution_id = ? and id = ?", pay.institution(), range);
        seedAsSuperuser(1, "update invoicing_fiscal_document set authorized_to = 2000000000 where institution_id = ? "
                + "and cai_range_id = ?", pay.institution(), range);

        long started = System.nanoTime();
        RangeContinuityView row = row(pay, range);
        SequenceContinuityDetail detail = viewSequenceContinuity().get(pay.accountant(), request(), range, 0, 50, null);
        long millis = (System.nanoTime() - started) / 1_000_000;

        assertThat(row.missingNumbers()).isEqualTo(1_000_000_000L);
        assertThat(detail.gapIntervals()).containsExactly(NumberIntervalView.of(new NumberInterval(2, 1_000_000_001L)));
        assertThat(millis).as("list and detail took %d ms", millis).isLessThan(10_000);
    }

    @Test
    void aRejectedRequestThenAnApprovedOneIsOneVoidedNumberJustifiedOnce() throws SQLException {
        Pay pay = seedInvoicing(1);
        InvoiceView first = invoiceOf(pay, 0);
        InvoiceVoidRequestView rejected = requestInvoiceVoid().request(pay.accountant(), request(), "ask-1", first.id(),
                "receiver_data_error", TEXT);
        decideInvoiceVoid().reject(pay.administrator(), request(), "dec-1", rejected.id());
        InvoiceVoidRequestView approved = requestInvoiceVoid().request(pay.accountant(), request(), "ask-2", first.id(),
                "issued_in_error", TEXT);
        decideInvoiceVoid().approve(pay.administrator(), request(), "dec-2", approved.id());
        UUID range = invoiceRange(pay);

        RangeContinuityView row = row(pay, range);
        SequenceContinuityDetail detail = viewSequenceContinuity().get(pay.accountant(), request(), range, 0, 50, null);

        assertThat(row.voided()).isOne();
        assertThat(row.justifiedVoided()).isOne();
        assertThat(row.unjustifiedGaps()).isZero();
        assertThat(detail.voidedNumbers().total()).isOne();
        assertThat(detail.voidedNumbers().items()).hasSize(1);
        assertThat(detail.voidedNumbers().items().get(0).decision().reasonCode()).isEqualTo("issued_in_error");
    }

    private static String hashOfEverything(UUID institution) throws SQLException {
        String sql = "select md5(concat_ws('#', "
                + "(select string_agg(t::text, '|' order by t::text) from invoicing_cai_range t where institution_id = ?), "
                + "(select string_agg(t::text, '|' order by t::text) from invoicing_fiscal_document t where institution_id = ?), "
                + "(select string_agg(t::text, '|' order by t::text) from invoicing_invoice_void_request t where institution_id = ?), "
                + "(select string_agg(t::text, '|' order by t::text) from invoicing_invoice_void_decision t where institution_id = ?), "
                + "(select string_agg(t::text, '|' order by t::text) from shared_audit_log t where institution_id = ?)))";
        try (Connection c = SharedPostgresContainer.connectionAs("postgres"); java.sql.PreparedStatement s = c.prepareStatement(sql)) {
            for (int i = 1; i <= 5; i++) {
                s.setObject(i, institution);
            }
            try (java.sql.ResultSet rs = s.executeQuery()) {
                rs.next();
                return rs.getString(1);
            }
        }
    }

    @Test
    void everyReadLeavesTheDataOfTheInvolvedTablesByteIdentical() throws SQLException {
        Pay pay = seedInvoicing(2);
        InvoiceView first = invoiceOf(pay, 0);
        invoiceOf(pay, 1);
        InvoiceVoidRequestView asked = requestInvoiceVoid().request(pay.accountant(), request(), "ask-1", first.id(),
                "receiver_data_error", TEXT);
        decideInvoiceVoid().approve(pay.administrator(), request(), "dec-1", asked.id());
        UUID range = invoiceRange(pay);
        ViewSequenceContinuity view = viewSequenceContinuity();
        String before = hashOfEverything(pay.institution());

        view.list(pay.accountant(), request(), 0, 200, null, null, null);
        view.list(pay.cashier(), request(), 0, 1, "rangeFrom,desc", "invoice", "active");
        view.get(pay.accountant(), request(), range, 0, 50, null);
        view.get(pay.administrator(), request(), range, 0, 1, "sequenceNumber,desc");

        assertThat(hashOfEverything(pay.institution())).isEqualTo(before);
    }
}
