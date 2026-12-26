package com.confia.invoicing.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.invoicing.InvoicingFixture;
import com.confia.invoicing.domain.InvalidCaiRangeValueException;
import com.confia.invoicing.domain.NumberInterval;
import com.confia.invoicing.domain.ResourceNotFoundException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The fiscal sequence continuity report against a real PostgreSQL (docs/cortes/invoicing-sequence-continuity.md): the figures of each
 * range, the gaps that the database would refuse and that the test seeds by hand (as the superuser, triggers off), the voided numbers
 * with their approved decision, the numbers not used of a range that stopped, and the isolation between institutions. Institutions,
 * people and amounts are fictional and every fiscal value is PROVISIONAL (risk R02).
 */
class SequenceContinuityIT extends InvoicingFixture {

    private static final String TEXT = "El nombre del receptor se digito mal en la factura";

    private static NumberIntervalView gap(long from, long to) {
        return NumberIntervalView.of(new NumberInterval(from, to));
    }

    private InvoiceView issue(Pay pay, UUID payment) {
        return issueInvoice().issue(pay.cashier(), request(), "inv-" + UUID.randomUUID(), payment, EST, POINT);
    }

    private InvoiceView invoiceOf(Pay pay, int student) {
        return issue(pay, cashPaymentOf(pay, student, "1650.00").id());
    }

    /** The first range of invoices of the institution (the one {@link #seedInvoicing} activates). */
    private UUID invoiceRange(Pay pay) throws SQLException {
        return UUID.fromString(text(pay, "select id from invoicing_cai_range where institution_id = ? and document_type = 'invoice' "
                + "order by range_from limit 1", pay.institution()));
    }

    private RangeContinuityView row(Pay pay, UUID range) {
        return viewSequenceContinuity().list(pay.accountant(), request(), 0, 200, null, null, null).items().stream()
                .filter(found -> found.id().equals(range)).findFirst().orElseThrow();
    }

    private SequenceContinuityDetail detail(Pay pay, UUID range) {
        return viewSequenceContinuity().get(pay.accountant(), request(), range, 0, 50, null);
    }

    /** An institution with its charges and guardians but no range yet. */
    private Pay seedBare(int students) throws SQLException {
        Pay pay = seedPayments(students);
        accrueFebruary(pay.env(), "feb");
        accrue(pay.env(), "mar", MARCH);
        UUID guardian = guardian(pay, "Maria", "Perez", RTN);
        for (UUID student : pay.env().students()) {
            link(pay, guardian, student);
        }
        return pay;
    }

    @Test
    void aRangeWhoseNumbersAllHaveADocumentShowsItsFiguresAndNoGap() throws SQLException {
        Pay pay = seedInvoicing(3);
        invoiceOf(pay, 0);
        invoiceOf(pay, 1);
        invoiceOf(pay, 2);
        UUID range = invoiceRange(pay);

        RangeContinuityView row = row(pay, range);

        assertThat(row.rangeFrom()).isOne();
        assertThat(row.rangeTo()).isEqualTo(1000);
        assertThat(row.currentNumber()).isEqualTo(3);
        assertThat(row.issued()).isEqualTo(3);
        assertThat(row.inForce()).isEqualTo(3);
        assertThat(row.voided()).isZero();
        assertThat(row.missingNumbers()).isZero();
        assertThat(row.unjustifiedGaps()).isZero();
        assertThat(row.hasIntegrityDefect()).isFalse();
        assertThat(row.status()).isEqualTo("active");
        assertThat(row.availableNumbers()).isEqualTo(997);
        assertThat(row.unusedNumbers()).isZero();
        SequenceContinuityDetail detail = detail(pay, range);
        assertThat(detail.gapIntervals()).isEmpty();
        assertThat(detail.gapIntervalsTruncated()).isFalse();
        assertThat(detail.voidedNumbers().items()).isEmpty();
        assertThat(detail.voidedNumbers().total()).isZero();
    }

    @Test
    void anInvoiceVoidedWithItsApprovedDecisionAndIssuedAgainForTheSamePaymentIsTwoNumbersAndOneJustifiedVoid() throws SQLException {
        Pay pay = seedInvoicing(1);
        UUID payment = cashPaymentOf(pay, 0, "1650.00").id();
        InvoiceView first = issue(pay, payment);
        InvoiceVoidRequestView asked = requestInvoiceVoid().request(pay.accountant(), request(), "ask-1", first.id(),
                "receiver_data_error", TEXT);
        decideInvoiceVoid().approve(pay.administrator(), request(), "dec-1", asked.id());
        InvoiceView second = issue(pay, payment);
        UUID range = invoiceRange(pay);

        RangeContinuityView row = row(pay, range);

        assertThat(second.sequenceNumber()).isEqualTo(2);
        assertThat(row.issued()).isEqualTo(2);
        assertThat(row.inForce()).isOne();
        assertThat(row.voided()).isOne();
        assertThat(row.justifiedVoided()).isOne();
        assertThat(row.voidedWithoutDecision()).isZero();
        assertThat(row.unjustifiedGaps()).isZero();
        SequenceContinuityDetail detail = detail(pay, range);
        assertThat(detail.voidedNumbers().total()).isOne();
        VoidedNumber voided = detail.voidedNumbers().items().get(0);
        assertThat(voided.documentId()).isEqualTo(first.id());
        assertThat(voided.sequenceNumber()).isOne();
        assertThat(voided.documentNumber()).isEqualTo("001-002-01-00000001");
        assertThat(voided.justified()).isTrue();
        assertThat(voided.decision().decidedBy()).isEqualTo(pay.administrator().accountId());
        assertThat(voided.decision().reasonCode()).isEqualTo("receiver_data_error");
        assertThat(voided.decision().decidedAt()).isNotNull();
        assertThat(voided.issuedAt()).isNotNull();
    }

    @Test
    void anInvoiceWithACreditNoteIsInForceAndIsNotAGapAndTheNoteCountsInItsOwnRange() throws SQLException {
        Pay pay = seedInvoicing(1);
        UUID noteRange = activeNoteRange(pay, EST, POINT, 1, 1000, today().plusDays(300));
        InvoiceView invoice = invoiceOf(pay, 0);
        issueCreditNote().issue(pay.accountant(), request(), "note-1", new IssueCreditNote.Command(invoice.id(),
                List.of(new IssueCreditNote.LineRequest(1, "100.00", "HNL")), "amount_error", null));

        RangeContinuityView invoices = row(pay, invoiceRange(pay));
        RangeContinuityView notes = row(pay, noteRange);

        assertThat(invoices.issued()).isOne();
        assertThat(invoices.inForce()).as("a credited invoice stays in force").isOne();
        assertThat(invoices.voided()).isZero();
        assertThat(invoices.unjustifiedGaps()).isZero();
        assertThat(notes.documentType()).isEqualTo("credit_note");
        assertThat(notes.issued()).isOne();
        assertThat(notes.currentNumber()).isOne();
        assertThat(notes.unjustifiedGaps()).isZero();
    }

    @Test
    void aCounterMovedAheadByHandMakesTheNumbersWithoutDocumentUnjustifiedGapsListedAsOneInterval() throws SQLException {
        Pay pay = seedInvoicing(2);
        invoiceOf(pay, 0);
        invoiceOf(pay, 1);
        UUID range = invoiceRange(pay);
        seedAsSuperuser(1, "update invoicing_cai_range set current_number = current_number + 5 where institution_id = ? and id = ?",
                pay.institution(), range);

        RangeContinuityView row = row(pay, range);

        assertThat(row.currentNumber()).isEqualTo(7);
        assertThat(row.missingNumbers()).isEqualTo(5);
        assertThat(row.unjustifiedGaps()).isEqualTo(5);
        assertThat(row.hasIntegrityDefect()).isTrue();
        SequenceContinuityDetail detail = detail(pay, range);
        assertThat(detail.gapIntervals()).containsExactly(gap(3, 7));
        assertThat(detail.gapIntervalsTruncated()).isFalse();
    }

    @Test
    void aHugeCounterJumpIsOneIntervalAndNeverAListOfTheNumbers() throws SQLException {
        Pay pay = seedInvoicing(1);
        invoiceOf(pay, 0);
        UUID range = invoiceRange(pay);
        seedAsSuperuser(1, "update invoicing_cai_range set range_to = 9007199254740991, current_number = 9000000000000000 "
                + "where institution_id = ? and id = ?", pay.institution(), range);
        seedAsSuperuser(1, "update invoicing_fiscal_document set authorized_to = 9007199254740991 where institution_id = ? "
                + "and cai_range_id = ?", pay.institution(), range);

        RangeContinuityView row = row(pay, range);
        SequenceContinuityDetail detail = detail(pay, range);

        assertThat(row.missingNumbers()).isEqualTo(8_999_999_999_999_999L);
        assertThat(detail.gapIntervals()).containsExactly(gap(2, 9_000_000_000_000_000L));
    }

    @Test
    void gapsInTheMiddleAndAtTheEndAreSeparateIntervalsInOrder() throws SQLException {
        Pay pay = seedInvoicing(3);
        invoiceOf(pay, 0);
        invoiceOf(pay, 1);
        invoiceOf(pay, 2);
        UUID range = invoiceRange(pay);
        // Documents 1, 2 and 5 of a counter at 6: the numbers 3, 4 and 6 have no document.
        seedAsSuperuser(1, "update invoicing_fiscal_document set sequence_number = 5 where institution_id = ? and cai_range_id = ? "
                + "and sequence_number = 3", pay.institution(), range);
        seedAsSuperuser(1, "update invoicing_cai_range set current_number = 6 where institution_id = ? and id = ?", pay.institution(),
                range);

        RangeContinuityView row = row(pay, range);
        SequenceContinuityDetail detail = detail(pay, range);

        assertThat(row.issued()).isEqualTo(3);
        assertThat(row.missingNumbers()).isEqualTo(3);
        assertThat(row.unjustifiedGaps()).isEqualTo(3);
        assertThat(detail.gapIntervals()).containsExactly(gap(3, 4), gap(6, 6));
    }

    @Test
    void aVoidedInvoiceWithoutAnApprovedDecisionIsAnUnjustifiedGapShownWithoutDecision() throws SQLException {
        Pay pay = seedInvoicing(2);
        InvoiceView first = invoiceOf(pay, 0);
        invoiceOf(pay, 1);
        UUID range = invoiceRange(pay);
        seedAsSuperuser(1, "update invoicing_fiscal_document set status = 'voided' where institution_id = ? and id = ?",
                pay.institution(), first.id());

        RangeContinuityView row = row(pay, range);
        SequenceContinuityDetail detail = detail(pay, range);

        assertThat(row.voided()).isOne();
        assertThat(row.justifiedVoided()).isZero();
        assertThat(row.voidedWithoutDecision()).isOne();
        assertThat(row.missingNumbers()).isZero();
        assertThat(row.unjustifiedGaps()).isOne();
        assertThat(row.hasIntegrityDefect()).isTrue();
        assertThat(detail.gapIntervals()).as("the number has a document: it is not a missing number").isEmpty();
        assertThat(detail.voidedNumbers().items()).singleElement().satisfies(voided -> {
            assertThat(voided.justified()).isFalse();
            assertThat(voided.decision()).isNull();
            assertThat(voided.sequenceNumber()).isOne();
        });
    }

    @Test
    void aRejectedDecisionDoesNotJustifyAVoidedInvoice() throws SQLException {
        Pay pay = seedInvoicing(1);
        InvoiceView invoice = invoiceOf(pay, 0);
        InvoiceVoidRequestView asked = requestInvoiceVoid().request(pay.accountant(), request(), "ask-1", invoice.id(),
                "issued_in_error", TEXT);
        decideInvoiceVoid().reject(pay.administrator(), request(), "dec-1", asked.id());
        UUID range = invoiceRange(pay);
        seedAsSuperuser(1, "update invoicing_fiscal_document set status = 'voided' where institution_id = ? and id = ?",
                pay.institution(), invoice.id());

        RangeContinuityView row = row(pay, range);

        assertThat(row.voidedWithoutDecision()).as("a rejection is not an approval").isOne();
        assertThat(detail(pay, range).voidedNumbers().items()).singleElement().satisfies(voided -> assertThat(voided.justified()).isFalse());
    }

    @Test
    void aSuspendedRangeWithoutDocumentsHasAllItsNumbersUnusedAndNoGap() throws SQLException {
        Pay pay = seedInvoicing(1);
        UUID suspended = activeRange(pay, EST, "009", 500, 599, today().plusDays(300));
        ownerExec(pay, "update invoicing_cai_range set status = 'suspended', suspended_by = ?, suspended_at = clock_timestamp(), "
                + "suspension_reason = 'Prueba de suspension' where institution_id = ? and id = ?", pay.accountant().accountId(),
                pay.institution(), suspended);

        RangeContinuityView row = row(pay, suspended);

        assertThat(row.status()).isEqualTo("suspended");
        assertThat(row.issued()).isZero();
        assertThat(row.unjustifiedGaps()).isZero();
        assertThat(row.unusedNumbers()).isEqualTo(100);
        assertThat(row.availableNumbers()).isZero();
        assertThat(row.authorizedNumbers()).isEqualTo(100);
    }

    @Test
    void anActiveRangeWithoutDocumentsReportsItsNumbersAsAvailableNotAsUnused() throws SQLException {
        Pay pay = seedInvoicing(1);
        UUID range = invoiceRange(pay);

        RangeContinuityView row = row(pay, range);

        assertThat(row.issued()).isZero();
        assertThat(row.unusedNumbers()).isZero();
        assertThat(row.availableNumbers()).isEqualTo(1000);
    }

    @Test
    void aRangeExhaustedExactlyHasNoGapNothingUnusedAndNothingAvailable() throws SQLException {
        Pay pay = seedInvoicing(2);
        UUID last = activeRange(pay, EST, "003", 7, 7, todayInHonduras().plusDays(300));
        issueInvoice().issue(pay.cashier(), request(), "inv-last", cashPaymentOf(pay, 0, "1650.00").id(), EST, "003");

        RangeContinuityView row = row(pay, last);

        assertThat(row.status()).isEqualTo("exhausted");
        assertThat(row.currentNumber()).isEqualTo(7);
        assertThat(row.issued()).isOne();
        assertThat(row.unjustifiedGaps()).isZero();
        assertThat(row.unusedNumbers()).isZero();
        assertThat(row.availableNumbers()).isZero();
    }

    @Test
    void theBoundaryBetweenTwoConsecutiveRangesOfTheSameCombinationIsNotAGap() throws SQLException {
        Pay pay = seedBare(1);
        UUID first = activeRange(pay, EST, POINT, 1, 1, todayInHonduras().plusDays(300));
        issue(pay, cashPaymentOf(pay, 0, "1650.00").id());
        UUID second = activeRange(pay, EST, POINT, 2, 10, todayInHonduras().plusDays(300));
        issue(pay, cashPaymentOf(pay, 0, "1650.00").id());

        RangeContinuityView one = row(pay, first);
        RangeContinuityView two = row(pay, second);

        assertThat(one.status()).isEqualTo("exhausted");
        assertThat(one.issued()).isOne();
        assertThat(one.unjustifiedGaps()).isZero();
        assertThat(two.rangeFrom()).isEqualTo(2);
        assertThat(two.currentNumber()).isEqualTo(2);
        assertThat(two.issued()).isOne();
        assertThat(two.unjustifiedGaps()).isZero();
        assertThat(two.missingNumbers()).isZero();
        assertThat(two.availableNumbers()).isEqualTo(8);
    }

    @Test
    void theListIsOneRowPerRangeSortedByTheCombinationAndFilteredByTypeAndStatus() throws SQLException {
        Pay pay = seedInvoicing(1);
        UUID invoices = invoiceRange(pay);
        UUID notes = activeNoteRange(pay, EST, POINT, 1, 50, today().plusDays(300));
        UUID other = activeRange(pay, "002", POINT, 1, 50, today().plusDays(300));
        ViewSequenceContinuity view = viewSequenceContinuity();

        List<UUID> all = ids(view.list(pay.accountant(), request(), 0, 50, null, null, null));
        assertThat(all).as("establishment, then emission point, then type code (credit_note before invoice), then first number")
                .containsExactly(notes, invoices, other);
        assertThat(ids(view.list(pay.accountant(), request(), 0, 50, null, "credit_note", null))).containsExactly(notes);
        assertThat(ids(view.list(pay.accountant(), request(), 0, 50, null, "credit_note", "suspended"))).isEmpty();
        assertThat(ids(view.list(pay.accountant(), request(), 0, 50, null, "invoice", "active"))).hasSize(2);
        Page<RangeContinuityView> second = view.list(pay.accountant(), request(), 1, 2, "rangeFrom,desc", null, null);
        assertThat(second.total()).isEqualTo(3);
        assertThat(second.items()).hasSize(1);
        assertThat(second.page()).isOne();
        assertThat(second.size()).isEqualTo(2);
    }

    private static List<UUID> ids(Page<RangeContinuityView> page) {
        List<UUID> ids = new ArrayList<>();
        page.items().forEach(row -> ids.add(row.id()));
        return ids;
    }

    @Test
    void theVoidedNumbersOfARangeArePagedByTheServerInNumberOrder() throws SQLException {
        Pay pay = seedInvoicing(3);
        UUID range = invoiceRange(pay);
        for (int student = 0; student < 3; student++) {
            InvoiceView invoice = invoiceOf(pay, student);
            InvoiceVoidRequestView asked = requestInvoiceVoid().request(pay.accountant(), request(), "ask-" + student, invoice.id(),
                    "other", TEXT + " numero " + student);
            decideInvoiceVoid().approve(pay.administrator(), request(), "dec-" + student, asked.id());
        }

        SequenceContinuityDetail firstPage = viewSequenceContinuity().get(pay.accountant(), request(), range, 0, 2, null);
        SequenceContinuityDetail secondPage = viewSequenceContinuity().get(pay.accountant(), request(), range, 1, 2, "sequenceNumber,desc");

        assertThat(firstPage.voidedNumbers().total()).isEqualTo(3);
        assertThat(firstPage.voidedNumbers().items()).extracting(VoidedNumber::sequenceNumber).containsExactly(1L, 2L);
        assertThat(secondPage.voidedNumbers().items()).extracting(VoidedNumber::sequenceNumber).containsExactly(1L);
        assertThat(firstPage.range().justifiedVoided()).isEqualTo(3);
    }

    @Test
    void theListRefusesAPageOutOfRangeASortOutsideTheAllowListAndAnUnknownTypeOrStatus() throws SQLException {
        Pay pay = seedInvoicing(1);
        ViewSequenceContinuity view = viewSequenceContinuity();

        assertThatThrownBy(() -> view.list(pay.accountant(), request(), 0, 201, null, null, null))
                .isInstanceOf(InvalidCaiRangeValueException.class);
        assertThatThrownBy(() -> view.list(pay.accountant(), request(), -1, 10, null, null, null))
                .isInstanceOf(InvalidCaiRangeValueException.class);
        assertThatThrownBy(() -> view.list(pay.accountant(), request(), 0, 10, "cai", null, null))
                .isInstanceOf(InvalidCaiRangeValueException.class);
        assertThatThrownBy(() -> view.list(pay.accountant(), request(), 0, 10, null, "receipt-x", null))
                .isInstanceOf(InvalidCaiRangeValueException.class);
        assertThatThrownBy(() -> view.list(pay.accountant(), request(), 0, 10, null, null, "Active"))
                .isInstanceOf(InvalidCaiRangeValueException.class);
        assertThatThrownBy(() -> view.get(pay.accountant(), request(), invoiceRange(pay), 0, 10, "issuedAt"))
                .isInstanceOf(InvalidCaiRangeValueException.class);
    }

    @Test
    void anotherInstitutionNeverSeesTheRangesNorReadsTheDetailOfARange() throws SQLException {
        Pay a = seedInvoicing(1);
        invoiceOf(a, 0);
        Pay b = seedInvoicing(1);
        invoiceOf(b, 0);
        UUID rangeOfA = invoiceRange(a);
        UUID rangeOfB = invoiceRange(b);

        Page<RangeContinuityView> seenByA = viewSequenceContinuity().list(a.accountant(), request(), 0, 50, null, null, null);

        assertThat(seenByA.total()).isOne();
        assertThat(ids(seenByA)).containsExactly(rangeOfA);
        assertThat(ids(viewSequenceContinuity().list(b.accountant(), request(), 0, 50, null, null, null))).containsExactly(rangeOfB);
        assertThatThrownBy(() -> viewSequenceContinuity().get(b.accountant(), request(), rangeOfA, 0, 10, null))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> viewSequenceContinuity().get(a.accountant(), request(), UUID.randomUUID(), 0, 10, null))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void readingTheReportWritesNothing() throws SQLException {
        Pay pay = seedInvoicing(1);
        invoiceOf(pay, 0);
        UUID range = invoiceRange(pay);
        String before = text(pay, "select (select count(*) from shared_audit_log where institution_id = ?) || ':' || (select "
                + "current_number from invoicing_cai_range where institution_id = ? and id = ?) || ':' || (select count(*) from "
                + "invoicing_fiscal_document where institution_id = ?)", pay.institution(), pay.institution(), range, pay.institution());

        row(pay, range);
        detail(pay, range);

        assertThat(text(pay, "select (select count(*) from shared_audit_log where institution_id = ?) || ':' || (select "
                + "current_number from invoicing_cai_range where institution_id = ? and id = ?) || ':' || (select count(*) from "
                + "invoicing_fiscal_document where institution_id = ?)", pay.institution(), pay.institution(), range, pay.institution()))
                .isEqualTo(before);
    }
}
