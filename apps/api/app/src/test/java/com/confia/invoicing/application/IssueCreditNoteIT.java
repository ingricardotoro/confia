package com.confia.invoicing.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.invoicing.InvoicingFixture;
import com.confia.invoicing.domain.CreditNoteExceedsUncreditedException;
import com.confia.invoicing.domain.CreditNoteReasonRequiredException;
import com.confia.invoicing.domain.CreditNoteSameActorException;
import com.confia.invoicing.domain.IdempotencyKeyRequiredException;
import com.confia.invoicing.domain.InvalidFiscalDocumentException;
import com.confia.invoicing.domain.NoActiveCaiRangeException;
import com.confia.invoicing.domain.ResourceNotFoundException;
import com.confia.kernel.CurrencyCode;
import com.confia.kernel.Money;
import com.confia.payments.application.PageRequest;
import com.confia.payments.application.PaymentDetail;
import com.confia.payments.application.PaymentFilter;
import com.confia.payments.application.RegisterPayment;
import com.confia.payments.domain.InvalidPaymentsValueException;
import com.confia.payments.domain.PaymentInvoicedException;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.IdempotencyPayloadMismatchException;
import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.IntFunction;
import org.junit.jupiter.api.Test;

/**
 * The issuance of a credit note against a real PostgreSQL (docs/cortes/invoicing-credit-notes.md): the document, its lines, the counter
 * of its range, the status of the invoice, the CREDIT_NOTE transaction of the ledger built from the accounts the charges used, the
 * credit the student keeps and the audit entry, all in one transaction; INV-29 under concurrency; the numbers without gaps; the refusals
 * that leave every table as it was; the credit applied and refunded by the flows that exist; the isolation between institutions.
 * Institutions, people, amounts and the RTN are fictional and every fiscal value is PROVISIONAL (risk R02).
 */
class IssueCreditNoteIT extends InvoicingFixture {

    private static final String OTHER = "other";
    private static final String PRIVATE_TEXT = "Texto privado de prueba que nombra a alguien";
    private static final String WHY = "El encargado pide la devolucion del saldo";

    private record Invoiced(Pay pay, UUID payment, InvoiceView invoice) {
    }

    private static Money hnl(String amount) {
        return Money.of(amount, CurrencyCode.HNL);
    }

    /** An institution with a range of notes for the point of the invoices and the invoice (issued by the cashier) of a payment. */
    private Invoiced invoiced(String payment) throws SQLException {
        Pay pay = seedInvoicing(1);
        activeNoteRange(pay, EST, POINT, 1, 1000, today().plusDays(300));
        return invoicedBy(pay, payment);
    }

    private Invoiced invoicedBy(Pay pay, String payment) {
        PaymentDetail paid = cashPaymentOf(pay, 0, payment);
        InvoiceView invoice = issueInvoice().issue(pay.cashier(), request(), "inv-" + UUID.randomUUID(), paid.id(), EST, POINT);
        return new Invoiced(pay, paid.id(), invoice);
    }

    private static IssueCreditNote.Command command(UUID invoice, String reason, String text, String... amountsByLine) {
        List<IssueCreditNote.LineRequest> lines = new ArrayList<>();
        for (int i = 0; i < amountsByLine.length; i++) {
            lines.add(new IssueCreditNote.LineRequest(i + 1, amountsByLine[i], "HNL"));
        }
        return new IssueCreditNote.Command(invoice, lines, reason, text);
    }

    private CreditNoteView creditWith(Invoiced i, String key, String... amountsByLine) {
        return issueCreditNote().issue(i.pay().accountant(), request(), key, command(i.invoice().id(), "amount_error", null,
                amountsByLine));
    }

    private CreditNoteView credit(Invoiced i, String... amountsByLine) {
        return creditWith(i, "note-" + UUID.randomUUID(), amountsByLine);
    }

    /** Everything a refused command must leave as it was. */
    private String state(Invoiced i) throws SQLException {
        UUID inst = i.pay().institution();
        return text(i.pay(), "select (select count(*) from invoicing_fiscal_document where institution_id = ? and document_type = "
                + "'credit_note') || ':' || (select count(*) from invoicing_fiscal_document_line where institution_id = ? and "
                + "original_line_id is not null) || ':' || (select count(*) from ledger_transaction where institution_id = ?) "
                + "|| ':' || (select count(*) from ledger_entry where institution_id = ?) || ':' || (select count(*) from "
                + "payments_payment where institution_id = ?) || ':' || (select count(*) from shared_audit_log where "
                + "institution_id = ?) || ':' || (select coalesce(max(current_number), -1) from invoicing_cai_range where "
                + "institution_id = ? and document_type = 'credit_note') || ':' || (select status from invoicing_fiscal_document "
                + "where institution_id = ? and id = ?)", inst, inst, inst, inst, inst, inst, inst, inst, i.invoice().id());
    }

    private long count(Invoiced i, String sql, Object... parameters) throws SQLException {
        return Long.parseLong(text(i.pay(), sql, parameters));
    }

    private long noteCounter(Invoiced i) throws SQLException {
        return count(i, "select current_number::text from invoicing_cai_range where institution_id = ? and document_type = "
                + "'credit_note'", i.pay().institution());
    }

    /** The entries of a transaction as {@code code:side:amount}, ordered, with the code of the account. */
    private String entriesOf(Invoiced i, UUID transaction) throws SQLException {
        return text(i.pay(), "select string_agg(a.code || ':' || e.side || ':' || e.amount::numeric(14,2), ',' order by a.code, "
                + "e.side) from ledger_entry e join ledger_account a on a.institution_id = e.institution_id and a.id = "
                + "e.account_id where e.institution_id = ? and e.transaction_id = ?", i.pay().institution(), transaction);
    }

    private UUID ledgerOf(Invoiced i, UUID note) throws SQLException {
        return UUID.fromString(text(i.pay(), "select id::text from ledger_transaction where institution_id = ? and kind = "
                + "'CREDIT_NOTE' and source_ref_id = ?", i.pay().institution(), note));
    }

    private UUID guardianOf(Invoiced i) throws SQLException {
        return UUID.fromString(text(i.pay(), "select guardian_id::text from guardians_guardian_student where institution_id = ? "
                + "and student_id = ?", i.pay().institution(), i.pay().student(0)));
    }

    private String sumOfNotes(Invoiced i, String column) throws SQLException {
        return text(i.pay(), "select sum(" + column + ")::numeric(14,2) from invoicing_fiscal_document_line where institution_id = ? "
                + "and original_line_id is not null", i.pay().institution());
    }

    private String ledgerSum(Invoiced i, String code, String side) throws SQLException {
        return text(i.pay(), "select sum(e.amount)::numeric(14,2) from ledger_entry e join ledger_transaction t on t.id = "
                + "e.transaction_id and t.institution_id = e.institution_id where t.institution_id = ? and t.kind = 'CREDIT_NOTE' "
                + "and e.side = ? and e.account_id = (select id from ledger_account where institution_id = ? and code = ?)",
                i.pay().institution(), side, i.pay().institution(), code);
    }

    // --- the happy path ---

    @Test
    void aTotalNoteStoresTheDocumentPostsTheLedgerLeavesTheCreditAndAuditsInOneTransaction() throws SQLException {
        Invoiced i = invoiced("1650.00");
        UUID chargeId = i.invoice().lines().getFirst().chargeId();
        String chargeBefore = text(i.pay(), "select md5(c::text) from charges_charge c where institution_id = ? and id = ?",
                i.pay().institution(), chargeId);
        BigDecimal owedBefore = owed(i.pay(), i.pay().student(0));

        CreditNoteView note = issueCreditNote().issue(i.pay().accountant(), request(), "note-1",
                command(i.invoice().id(), OTHER, PRIVATE_TEXT, "1650.00"));

        assertThat(note.number()).isEqualTo("001-002-03-00000001");
        assertThat(note.documentType()).isEqualTo("credit_note");
        assertThat(note.status()).isEqualTo("issued");
        assertThat(note.subtotal()).isEqualTo(hnl("1500.00"));
        assertThat(note.discountTotal()).isEqualTo(hnl("0.00"));
        assertThat(note.taxTotal()).isEqualTo(hnl("150.00"));
        assertThat(note.grandTotal()).isEqualTo(hnl("1650.00"));
        assertThat(note.originalInvoiceId()).isEqualTo(i.invoice().id());
        assertThat(note.originalInvoiceNumber()).isEqualTo(i.invoice().number());
        assertThat(note.paymentId()).isEqualTo(i.payment());
        assertThat(note.reason()).isEqualTo(OTHER);
        assertThat(note.reasonText()).isEqualTo(PRIVATE_TEXT);
        assertThat(note.issuedBy()).isEqualTo(i.pay().accountant().accountId());
        assertThat(note.receiverName()).isEqualTo("Maria Perez");
        assertThat(note.receiverHasRtn()).isTrue();
        assertThat(note.contentHash()).matches("[0-9a-f]{64}");
        assertThat(note.lines()).hasSize(1);
        assertThat(note.lines().getFirst().originalLineNumber()).isEqualTo(1);
        assertThat(note.lines().getFirst().lineTotal()).isEqualTo(hnl("1650.00"));
        assertThat(note.issuer().name()).isEqualTo("Colegio de prueba");

        // The document and its lines, the counter of its own range, and the invoice that moved forward.
        assertThat(noteCounter(i)).isEqualTo(1);
        assertThat(text(i.pay(), "select status from invoicing_fiscal_document where institution_id = ? and id = ?",
                i.pay().institution(), i.invoice().id())).isEqualTo("credited");
        assertThat(text(i.pay(), "select original_document_id::text || ':' || credit_reason_code || ':' || issued_by from "
                + "invoicing_fiscal_document where institution_id = ? and id = ?", i.pay().institution(), note.id()))
                .isEqualTo(i.invoice().id() + ":other:" + i.pay().accountant().accountId());
        String stored = text(i.pay(), "select receiver_rtn_encrypted from invoicing_fiscal_document where institution_id = ? and "
                + "id = ?", i.pay().institution(), note.id());
        assertThat(stored).startsWith("v1:").doesNotContain(RTN);

        // The ledger: the revenue and the tax payable of the charge debited, the receivable of the student credited, balanced.
        UUID posting = ledgerOf(i, note.id());
        assertThat(entriesOf(i, posting)).isEqualTo("1105:CREDIT:1650.00,2105:DEBIT:150.00,4105:DEBIT:1500.00");
        assertThat(text(i.pay(), "select source_module || ':' || effective_on || ':' || coalesce(reason, '-') from "
                + "ledger_transaction where id = ?", posting)).isEqualTo("invoicing:" + todayInHonduras()
                        + ":Credit note 001-002-03-00000001 (other)");
        assertThat(owed(i.pay(), i.pay().student(0))).isEqualByComparingTo(owedBefore.subtract(new BigDecimal("1650.00")));

        // The credit the student keeps: a confirmed row of source credit note, linked to the note and its posting.
        assertThat(text(i.pay(), "select source_kind || ':' || method || ':' || status || ':' || amount::numeric(14,2) || ':' || "
                + "student_id || ':' || credit_note_id || ':' || ledger_transaction_id || ':' || registered_by from "
                + "payments_payment where institution_id = ? and credit_note_id = ?", i.pay().institution(), note.id()))
                .isEqualTo("credit_note:CREDIT_NOTE:confirmed:1650.00:" + i.pay().student(0) + ":" + note.id() + ":" + posting + ":"
                        + i.pay().accountant().accountId());
        assertThat(count(i, "select count(*) from payments_payment where institution_id = ? and cash_session_id is not null "
                + "and credit_note_id is not null", i.pay().institution())).isZero();

        // The charge is never touched, and neither is the payment under the invoice.
        assertThat(text(i.pay(), "select md5(c::text) from charges_charge c where institution_id = ? and id = ?",
                i.pay().institution(), chargeId)).isEqualTo(chargeBefore);
        assertThat(getPayment().get(i.pay().accountant(), request(), i.payment()).status()).isEqualTo("confirmed");

        // One audit entry, with no RTN, no name and no free text.
        assertThat(count(i, "select count(*) from shared_audit_log where institution_id = ? and action = "
                + "'invoicing.credit-note.issued' and entity_id = ?", i.pay().institution(), note.id().toString())).isOne();
        String trail = text(i.pay(), "select after_value::text || coalesce(before_value::text, '') || coalesce(reason, '') from "
                + "shared_audit_log where institution_id = ? and action = 'invoicing.credit-note.issued'", i.pay().institution());
        assertThat(trail).contains(note.number()).contains(posting.toString()).doesNotContain(RTN).doesNotContain("Perez")
                .doesNotContain(PRIVATE_TEXT);

        // What the invoice and the note answer afterwards.
        InvoiceView read = viewInvoices().get(i.pay().accountant(), request(), i.invoice().id());
        assertThat(read.status()).isEqualTo("credited");
        assertThat(read.lines().getFirst().uncreditedTotal()).isEqualTo(hnl("0.00"));
        assertThat(read.creditNotes()).extracting(CreditNoteSummary::number).containsExactly(note.number());
        assertThat(read.creditNotes().getFirst().grandTotal()).isEqualTo(hnl("1650.00"));
        CreditNoteView readNote = viewCreditNotes().get(i.pay().accountant(), request(), note.id());
        assertThat(readNote.number()).isEqualTo(note.number());
        assertThat(readNote.contentHash()).isEqualTo(note.contentHash());
        assertThat(readNote.reasonText()).isEqualTo(PRIVATE_TEXT);
        assertThat(readNote.lines().getFirst().originalLineNumber()).isEqualTo(1);
        assertThat(readNote.receiverHasRtn()).isTrue();
    }

    @Test
    void thePostingUsesTheAccountsTheChargeUsedWhenItAccruedAndNotTheMapInForceNow() throws SQLException {
        Invoiced i = invoiced("1650.00");
        UUID newRevenue = UUID.randomUUID();
        UUID newTax = UUID.randomUUID();
        ownerExec(i.pay(), "insert into ledger_account (institution_id, id, code, name, account_type, holds_student_balances) "
                + "values (?, ?, '4999', 'Ingreso nuevo', 'INCOME', false)", i.pay().institution(), newRevenue);
        ownerExec(i.pay(), "insert into ledger_account (institution_id, id, code, name, account_type, holds_student_balances) "
                + "values (?, ?, '2999', 'Impuesto nuevo', 'LIABILITY', false)", i.pay().institution(), newTax);
        ownerExec(i.pay(), "update charges_posting_account set ledger_account_id = ? where institution_id = ? and purpose = "
                + "'REVENUE'", newRevenue, i.pay().institution());
        ownerExec(i.pay(), "update charges_posting_account set ledger_account_id = ? where institution_id = ? and purpose = "
                + "'TAX_PAYABLE'", newTax, i.pay().institution());

        CreditNoteView note = credit(i, "1650.00");

        assertThat(entriesOf(i, ledgerOf(i, note.id()))).isEqualTo("1105:CREDIT:1650.00,2105:DEBIT:150.00,4105:DEBIT:1500.00");
    }

    @Test
    void aPartialNoteThenTheNoteThatClosesTheLineCreditExactlyTheLineAndTheNumbersFollowWithNoGap() throws SQLException {
        Invoiced i = invoiced("1650.00");

        CreditNoteView first = credit(i, "500.00");

        // 500.00 of 1,650.00: the tax is 500 x 150 / 1650 = 45.45 and the price 454.55.
        assertThat(first.number()).isEqualTo("001-002-03-00000001");
        assertThat(first.taxTotal()).isEqualTo(hnl("45.45"));
        assertThat(first.subtotal()).isEqualTo(hnl("454.55"));
        assertThat(entriesOf(i, ledgerOf(i, first.id()))).isEqualTo("1105:CREDIT:500.00,2105:DEBIT:45.45,4105:DEBIT:454.55");
        assertThat(viewInvoices().get(i.pay().accountant(), request(), i.invoice().id()).lines().getFirst().uncreditedTotal())
                .isEqualTo(hnl("1150.00"));

        CreditNoteView second = credit(i, "1150.00");

        // The note that credits what is left credits exactly what is left: the notes of the line add up to the line.
        assertThat(second.number()).isEqualTo("001-002-03-00000002");
        assertThat(second.taxTotal()).isEqualTo(hnl("104.55"));
        assertThat(second.subtotal()).isEqualTo(hnl("1045.45"));
        assertThat(first.taxTotal().add(second.taxTotal())).isEqualTo(hnl("150.00"));
        assertThat(first.subtotal().add(second.subtotal())).isEqualTo(hnl("1500.00"));
        assertThat(noteCounter(i)).isEqualTo(2);
        assertThat(ledgerSum(i, "4105", "DEBIT")).isEqualTo("1500.00");
        InvoiceView read = viewInvoices().get(i.pay().accountant(), request(), i.invoice().id());
        assertThat(read.lines().getFirst().uncreditedTotal()).isEqualTo(hnl("0.00"));
        assertThat(read.creditNotes()).extracting(CreditNoteSummary::number).containsExactly(first.number(), second.number());

        String before = state(i);
        assertThatThrownBy(() -> credit(i, "0.01")).isInstanceOf(CreditNoteExceedsUncreditedException.class);
        assertThat(state(i)).as("the line is closed: a third note changes nothing").isEqualTo(before);
    }

    @Test
    void roundingAcrossSeveralNotesNeverLeavesAnotherCentThanTheLineHas() throws SQLException {
        Invoiced i = invoiced("1650.00");

        CreditNoteView a = credit(i, "333.33");
        CreditNoteView b = credit(i, "333.33");
        CreditNoteView c = credit(i, "333.33");
        CreditNoteView rest = credit(i, "650.01");

        // Each partial note prorates the tax with HALF_UP to the cent: 333.33 x 150 / 1650 = 30.30. The closing note credits the rest.
        assertThat(a.taxTotal()).isEqualTo(hnl("30.30"));
        assertThat(rest.taxTotal()).isEqualTo(hnl("59.10"));
        Money tax = a.taxTotal().add(b.taxTotal()).add(c.taxTotal()).add(rest.taxTotal());
        Money total = a.grandTotal().add(b.grandTotal()).add(c.grandTotal()).add(rest.grandTotal());
        assertThat(tax).isEqualTo(hnl("150.00"));
        assertThat(total).isEqualTo(hnl("1650.00"));
        assertThat(ledgerSum(i, "2105", "DEBIT")).isEqualTo("150.00");
        assertThat(ledgerSum(i, "4105", "DEBIT")).isEqualTo("1500.00");
        assertThat(viewInvoices().get(i.pay().accountant(), request(), i.invoice().id()).lines().getFirst().uncreditedTotal())
                .isEqualTo(hnl("0.00"));
    }

    @Test
    void anInvoiceOfTwoLinesIsCreditedByLineAndTheEntriesOfTheSameAccountShareOne() throws SQLException {
        Invoiced i = invoiced("3300.00");
        assertThat(i.invoice().lines()).hasSize(2);

        CreditNoteView note = issueCreditNote().issue(i.pay().accountant(), request(), "note-2-lines",
                command(i.invoice().id(), "concept_error", null, "1650.00", "825.00"));

        assertThat(note.lines()).extracting(CreditNoteView.Line::originalLineNumber).containsExactly(1, 2);
        assertThat(note.grandTotal()).isEqualTo(hnl("2475.00"));
        assertThat(entriesOf(i, ledgerOf(i, note.id()))).isEqualTo("1105:CREDIT:2475.00,2105:DEBIT:225.00,4105:DEBIT:2250.00");
        InvoiceView read = viewInvoices().get(i.pay().accountant(), request(), i.invoice().id());
        assertThat(read.lines()).extracting(InvoiceView.Line::uncreditedTotal).containsExactly(hnl("0.00"), hnl("825.00"));
    }

    @Test
    void anInvoiceWithNoTaxPostsNoTaxEntry() throws SQLException {
        Pay pay = seedPayments(1);
        // An exempt concept: not taxable, with no tax rate, so the charge carries no tax and the invoice line no rate.
        ownerExec(pay, "update catalog_payment_concept set is_taxable = false, tax_rate_id = null where institution_id = ?",
                pay.institution());
        accrueFebruary(pay.env(), "feb");
        link(pay, guardian(pay, "Maria", "Perez", RTN), pay.student(0));
        activeRange(pay, EST, POINT, 1, 1000, today().plusDays(300));
        activeNoteRange(pay, EST, POINT, 1, 1000, today().plusDays(300));
        Invoiced i = invoicedBy(pay, "1500.00");

        CreditNoteView note = credit(i, "1500.00");

        assertThat(note.lines().getFirst().taxRatePercent()).as("the line of an exempt charge has no rate").isNull();
        assertThat(note.taxTotal()).isEqualTo(hnl("0.00"));
        assertThat(entriesOf(i, ledgerOf(i, note.id()))).isEqualTo("1105:CREDIT:1500.00,4105:DEBIT:1500.00");
    }

    @Test
    void twoInvoicesOfTheSameChargeCreditExactlyThePostingOfTheCharge() throws SQLException {
        Pay pay = seedInvoicing(1);
        activeNoteRange(pay, EST, POINT, 1, 1000, today().plusDays(300));
        Invoiced first = invoicedBy(pay, "825.00");
        Invoiced second = invoicedBy(pay, "825.00");
        assertThat(second.invoice().lines().getFirst().chargeId()).isEqualTo(first.invoice().lines().getFirst().chargeId());

        CreditNoteView a = credit(first, "825.00");
        CreditNoteView b = credit(second, "825.00");

        assertThat(a.subtotal().add(b.subtotal())).isEqualTo(hnl("1500.00"));
        assertThat(a.taxTotal().add(b.taxTotal())).isEqualTo(hnl("150.00"));
        assertThat(b.number()).isEqualTo("001-002-03-00000002");
        assertThat(ledgerSum(first, "4105", "DEBIT")).isEqualTo("1500.00");
    }

    // --- a charge with a discount: the benefits entry ---

    private static final java.time.LocalDate JAN_1 = java.time.LocalDate.parse("2027-01-01");
    private static final java.time.LocalDate DEC_31 = java.time.LocalDate.parse("2027-12-31");

    /** A campaign discount of 10 % that applies to every charge of the concept, approved by another person (so it applies). */
    private void tenPercentCampaign(Pay pay) throws SQLException {
        var discounts = new com.confia.scholarships.application.ManageDiscounts(transactionRunner(),
                new com.confia.scholarships.infrastructure.JooqDiscountRepository(dsl),
                new com.confia.scholarships.infrastructure.JooqDiscountAssignmentRepository(dsl),
                new com.confia.catalog.infrastructure.JooqPaymentConceptDirectory(dsl),
                new com.confia.shared.infrastructure.JooqAuditLogWriter(dsl), NOW);
        var created = discounts.create(pay.administrator(), request(), "CAMP-10", "campaign",
                new com.confia.scholarships.application.ManageDiscounts.Draft("Descuento CAMP-10", "PERCENTAGE", "10", null, JAN_1,
                        DEC_31, false, java.util.Set.of(pay.env().concept())));
        new com.confia.scholarships.application.DecideDiscountChange(transactionRunner(),
                new com.confia.scholarships.infrastructure.JooqDiscountRepository(dsl),
                new com.confia.scholarships.infrastructure.JooqDiscountDecisionRepository(dsl),
                new com.confia.scholarships.infrastructure.JooqDiscountAssignmentRepository(dsl),
                new com.confia.catalog.infrastructure.JooqPaymentConceptDirectory(dsl),
                new com.confia.shared.infrastructure.JooqAuditLogWriter(dsl), NOW)
                        .approve(actorOf(pay.institution(), "super_admin"), request(), "approve-" + UUID.randomUUID(), created.id(),
                                created.version());
    }

    @Test
    void aChargeWithADiscountCreditsTheBenefitsAccountInProportionAndTheClosingNoteCreditsExactlyTheRest() throws SQLException {
        Pay pay = seedPayments(1);
        addBenefitsAccount(pay.env(), "EXPENSE");
        tenPercentCampaign(pay);
        accrueFebruary(pay.env(), "feb");
        link(pay, guardian(pay, "Maria", "Perez", RTN), pay.student(0));
        activeRange(pay, EST, POINT, 1, 1000, today().plusDays(300));
        activeNoteRange(pay, EST, POINT, 1, 1000, today().plusDays(300));
        // 1,500.00 less 150.00 of discount plus 135.00 of tax: the charge is 1,485.00 and posted Dr 1105 / Cr 4105 / Dr 5105 / Cr 2105.
        Invoiced i = invoicedBy(pay, "1485.00");
        assertThat(i.invoice().discountTotal()).isEqualTo(hnl("150.00"));
        assertThat(i.invoice().taxTotal()).isEqualTo(hnl("135.00"));

        CreditNoteView half = credit(i, "742.50");

        assertThat(half.discountTotal()).isEqualTo(hnl("75.00"));
        assertThat(half.taxTotal()).isEqualTo(hnl("67.50"));
        assertThat(half.subtotal()).isEqualTo(hnl("750.00"));
        assertThat(entriesOf(i, ledgerOf(i, half.id())))
                .isEqualTo("1105:CREDIT:742.50,2105:DEBIT:67.50,4105:DEBIT:750.00,5105:CREDIT:75.00");

        CreditNoteView rest = credit(i, "742.50");

        assertThat(rest.discountTotal()).isEqualTo(hnl("75.00"));
        assertThat(entriesOf(i, ledgerOf(i, rest.id())))
                .isEqualTo("1105:CREDIT:742.50,2105:DEBIT:67.50,4105:DEBIT:750.00,5105:CREDIT:75.00");
        assertThat(ledgerSum(i, "4105", "DEBIT")).as("the revenue the charge posted").isEqualTo("1500.00");
        assertThat(ledgerSum(i, "5105", "CREDIT")).as("the benefit the charge posted").isEqualTo("150.00");
        assertThat(ledgerSum(i, "2105", "DEBIT")).isEqualTo("135.00");
        assertThat(ledgerSum(i, "1105", "CREDIT")).isEqualTo("1485.00");
        assertThat(text(i.pay(), "select sum(case side when 'DEBIT' then amount else -amount end)::numeric(14,2) from ledger_entry "
                + "e join ledger_transaction t on t.id = e.transaction_id and t.institution_id = e.institution_id where "
                + "t.institution_id = ? and t.kind = 'CREDIT_NOTE'", i.pay().institution())).as("the notes balance").isEqualTo("0.00");
        assertThat(viewInvoices().get(i.pay().accountant(), request(), i.invoice().id()).lines().getFirst().uncreditedTotal())
                .isEqualTo(hnl("0.00"));
    }

    // --- the refusals leave every table as it was ---

    @Test
    void creditingMoreThanWhatIsLeftIsRefusedAndNothingIsWritten() throws SQLException {
        Invoiced i = invoiced("1650.00");
        String before = state(i);

        assertThatThrownBy(() -> credit(i, "1650.01")).isInstanceOf(CreditNoteExceedsUncreditedException.class);

        assertThat(state(i)).isEqualTo(before);
        creditWith(i, "key-ok", "1000.00");
        String afterFirst = state(i);
        assertThatThrownBy(() -> credit(i, "650.01")).isInstanceOf(CreditNoteExceedsUncreditedException.class);
        assertThat(state(i)).isEqualTo(afterFirst);
    }

    @Test
    void theRefusalsOfTheRequestAndTheDomainWriteNothing() throws SQLException {
        Invoiced i = invoiced("1650.00");
        String before = state(i);
        UUID invoice = i.invoice().id();
        AuthenticatedActor accountant = i.pay().accountant();

        assertThatThrownBy(() -> issueCreditNote().issue(accountant, request(), null, command(invoice, "amount_error", null,
                "10.00"))).isInstanceOf(IdempotencyKeyRequiredException.class);
        assertThatThrownBy(() -> issueCreditNote().issue(accountant, request(), "k-1", command(invoice, OTHER, "   ", "10.00")))
                .isInstanceOf(CreditNoteReasonRequiredException.class);
        assertThatThrownBy(() -> issueCreditNote().issue(accountant, request(), "k-2", command(invoice, "not_a_reason", null,
                "10.00"))).isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> issueCreditNote().issue(accountant, request(), "k-3", new IssueCreditNote.Command(invoice,
                List.of(), "amount_error", null))).isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> issueCreditNote().issue(accountant, request(), "k-4", lineOf(invoice, 9, "10.00", "HNL")))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> issueCreditNote().issue(accountant, request(), "k-5", lineOf(invoice, 1, "10.00", "USD")))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> issueCreditNote().issue(accountant, request(), "k-6", lineOf(invoice, 1, "10.005", "HNL")))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> issueCreditNote().issue(accountant, request(), "k-7", lineOf(invoice, 1, "0.00", "HNL")))
                .isInstanceOf(InvalidFiscalDocumentException.class);
        assertThatThrownBy(() -> issueCreditNote().issue(accountant, request(), "k-8", new IssueCreditNote.Command(invoice,
                List.of(new IssueCreditNote.LineRequest(1, "10.00", "HNL"), new IssueCreditNote.LineRequest(1, "10.00", "HNL")),
                "amount_error", null))).isInstanceOf(InvalidFiscalDocumentException.class);

        assertThat(state(i)).isEqualTo(before);
    }

    private static IssueCreditNote.Command lineOf(UUID invoice, int number, String amount, String currency) {
        return new IssueCreditNote.Command(invoice, List.of(new IssueCreditNote.LineRequest(number, amount, currency)),
                "amount_error", null);
    }

    @Test
    void theOneWhoIssuedTheInvoiceNeverCreditsItAndNothingIsWritten() throws SQLException {
        Invoiced i = invoiced("1650.00");
        String before = state(i);

        assertThatThrownBy(() -> issueCreditNote().issue(i.pay().cashier(), request(), "k-self", command(i.invoice().id(),
                "amount_error", null, "100.00"))).isInstanceOf(CreditNoteSameActorException.class);

        assertThat(state(i)).isEqualTo(before);
    }

    @Test
    void withoutAnActiveRangeOfNotesForThePointNothingIsIssuedAndNothingIsConsumed() throws SQLException {
        Pay pay = seedInvoicing(1);
        Invoiced i = invoicedBy(pay, "1650.00");
        String before = state(i);
        assertThatThrownBy(() -> credit(i, "100.00")).isInstanceOf(NoActiveCaiRangeException.class);
        assertThat(state(i)).isEqualTo(before);

        // A range of notes for another point is no range for this one.
        activeNoteRange(pay, EST, "009", 1, 1000, today().plusDays(300));
        assertThatThrownBy(() -> credit(i, "100.00")).isInstanceOf(NoActiveCaiRangeException.class);
        assertThat(count(i, "select count(*) from invoicing_fiscal_document where institution_id = ? and document_type = "
                + "'credit_note'", pay.institution())).isZero();
    }

    @Test
    void theInvoiceAndTheNoteOfAnotherInstitutionAreAbsentToAnActorOfThisOne() throws SQLException {
        Invoiced i = invoiced("1650.00");
        CreditNoteView note = credit(i, "100.00");
        Pay other = seedInvoicing(1);
        String before = state(i);

        assertThatThrownBy(() -> issueCreditNote().issue(other.accountant(), request(), "k-other", command(i.invoice().id(),
                "amount_error", null, "100.00"))).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> viewCreditNotes().get(other.accountant(), request(), note.id()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> viewCreditNotes().get(i.pay().accountant(), request(), i.invoice().id()))
                .as("an invoice is not a credit note").isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> viewInvoices().get(i.pay().accountant(), request(), note.id()))
                .as("a credit note is not an invoice").isInstanceOf(ResourceNotFoundException.class);
        assertThat(state(i)).isEqualTo(before);
    }

    // --- idempotency ---

    @Test
    void theSameKeyAndTheSameRequestAnswerTheSameNoteAndWriteNothingMore() throws SQLException {
        Invoiced i = invoiced("1650.00");
        CreditNoteView first = creditWith(i, "same-key", "500.00");
        String after = state(i);

        CreditNoteView again = creditWith(i, "same-key", "500.00");

        assertThat(again.id()).isEqualTo(first.id());
        assertThat(again.number()).isEqualTo(first.number());
        assertThat(again.contentHash()).isEqualTo(first.contentHash());
        assertThat(state(i)).isEqualTo(after);
    }

    @Test
    void theSameKeyForAnotherRequestOrAnotherPersonIsRefusedAndWritesNothing() throws SQLException {
        Invoiced i = invoiced("1650.00");
        creditWith(i, "same-key", "500.00");
        String after = state(i);
        AuthenticatedActor anotherPerson = i.pay().administrator();

        assertThatThrownBy(() -> creditWith(i, "same-key", "501.00")).isInstanceOf(IdempotencyPayloadMismatchException.class);
        assertThatThrownBy(() -> issueCreditNote().issue(i.pay().accountant(), request(), "same-key", command(i.invoice().id(),
                "concept_error", null, "500.00"))).isInstanceOf(IdempotencyPayloadMismatchException.class);
        assertThatThrownBy(() -> issueCreditNote().issue(anotherPerson, request(), "same-key", command(i.invoice().id(),
                "amount_error", null, "500.00"))).isInstanceOf(IdempotencyPayloadMismatchException.class);
        assertThat(state(i)).isEqualTo(after);
    }

    // --- concurrency (INV-29, the numbers) ---

    @Test
    void twoSimultaneousNotesThatTogetherExceedTheLineLetExactlyOneCommitAndLeaveNoGap() throws Exception {
        Invoiced i = invoiced("1650.00");

        List<Object> results = race(2, n -> creditWith(i, "race-" + n, "1000.00"));

        assertThat(results.stream().filter(r -> r instanceof CreditNoteView)).hasSize(1);
        assertThat(results.stream().filter(r -> !(r instanceof CreditNoteView)))
                .allMatch(r -> r instanceof CreditNoteExceedsUncreditedException);
        assertThat(count(i, "select count(*) from invoicing_fiscal_document where institution_id = ? and document_type = "
                + "'credit_note'", i.pay().institution())).isOne();
        assertThat(noteCounter(i)).as("the loser gave its number back").isOne();
        assertThat(count(i, "select count(*) from payments_payment where institution_id = ? and credit_note_id is not null",
                i.pay().institution())).isOne();
        assertThat(count(i, "select count(*) from ledger_transaction where institution_id = ? and kind = 'CREDIT_NOTE'",
                i.pay().institution())).isOne();
        assertThat(viewInvoices().get(i.pay().accountant(), request(), i.invoice().id()).lines().getFirst().uncreditedTotal())
                .isEqualTo(hnl("650.00"));
    }

    @Test
    void sixSimultaneousPartialNotesThatTogetherAreTheLineAllCommitWithConsecutiveNumbersAndTheLineAddsUpExactly()
            throws Exception {
        Invoiced i = invoiced("1650.00");
        BigDecimal owedBefore = owed(i.pay(), i.pay().student(0));

        List<Object> results = race(6, n -> creditWith(i, "six-" + n, "275.00"));

        assertThat(results).allMatch(r -> r instanceof CreditNoteView);
        assertThat(results.stream().map(r -> ((CreditNoteView) r).sequenceNumber()).sorted().toList())
                .containsExactly(1L, 2L, 3L, 4L, 5L, 6L);
        assertThat(noteCounter(i)).isEqualTo(6);
        assertThat(sumOfNotes(i, "line_total")).isEqualTo("1650.00");
        assertThat(sumOfNotes(i, "tax_amount")).isEqualTo("150.00");
        assertThat(sumOfNotes(i, "unit_price * quantity")).isEqualTo("1500.00");
        assertThat(count(i, "select count(*) from payments_payment where institution_id = ? and credit_note_id is not null",
                i.pay().institution())).isEqualTo(6);
        assertThat(owed(i.pay(), i.pay().student(0))).isEqualByComparingTo(owedBefore.subtract(new BigDecimal("1650.00")));
    }

    // --- what the credit and the invoiced payment do afterwards ---

    @Test
    void thePaymentOfAnInvoiceThatHasANoteStaysBlockedForReversal() throws SQLException {
        Invoiced i = invoiced("1650.00");
        credit(i, "1650.00");
        String before = state(i);

        assertThatThrownBy(() -> requestReversal().request(i.pay().accountant(), request(), "rev-1", i.payment(),
                "Cobro duplicado del mismo recibo de caja")).isInstanceOf(PaymentInvoicedException.class);

        assertThat(state(i)).isEqualTo(before);
        assertThat(getPayment().get(i.pay().accountant(), request(), i.payment()).status()).isEqualTo("confirmed");
    }

    @Test
    void theCreditOfANoteIsAppliedToTheNextChargeByTheExistingFlow() throws SQLException {
        Invoiced i = invoiced("1650.00");
        CreditNoteView note = credit(i, "1650.00");
        UUID credit = UUID.fromString(text(i.pay(), "select id::text from payments_payment where institution_id = ? and "
                + "credit_note_id = ?", i.pay().institution(), note.id()));

        applyCredit().apply(i.pay().cashier(), request(), "apply-1", i.pay().student(0), "HNL");

        assertThat(text(i.pay(), "select sum(amount)::numeric(14,2) from payments_payment_allocation where institution_id = ? and "
                + "payment_id = ?", i.pay().institution(), credit)).isEqualTo("1650.00");
        assertThat(viewCredit().view(i.pay().cashier(), request(), i.pay().student(0)).credits()).allSatisfy(
                c -> assertThat(c.available().amount()).isEqualByComparingTo(BigDecimal.ZERO));
    }

    @Test
    void theCreditOfANoteIsRefundedInCashByTheExistingFlowAndNothingIsRefundedTwice() throws SQLException {
        Invoiced i = invoiced("1650.00");
        credit(i, "1650.00");
        UUID guardian = guardianOf(i);
        var asked = requestCreditRefund().request(i.pay().accountant(), request(), "rq-1", i.pay().student(0), guardian, "CASH",
                "1650.00", WHY);
        decideCreditRefund().approve(i.pay().administrator(), request(), "ap-1", asked.id());

        deliverCreditRefund().deliverCash(i.pay().cashier(), request(), "dl-1", asked.id());

        assertThat(count(i, "select count(*) from ledger_transaction where institution_id = ? and kind = 'REFUND'",
                i.pay().institution())).isOne();
        assertThat(viewCredit().view(i.pay().cashier(), request(), i.pay().student(0)).credits()).allSatisfy(
                c -> assertThat(c.available().amount()).isEqualByComparingTo(BigDecimal.ZERO));
        assertThatThrownBy(() -> requestCreditRefund().request(i.pay().accountant(), request(), "rq-2", i.pay().student(0),
                guardian, "CASH", "0.01", WHY)).isInstanceOf(com.confia.payments.domain.RefundExceedsAvailableException.class);
    }

    @Test
    void theCreditOfANoteIsNeverAMethodToRegisterAPaymentOrToDeliverARefundButItsRowCanBeListed() throws SQLException {
        Invoiced i = invoiced("1650.00");
        UUID guardian = guardianOf(i);
        credit(i, "1650.00");

        assertThatThrownBy(() -> registerPayment().register(i.pay().cashier(), request(), "bad-method",
                new RegisterPayment.Command(i.pay().student(0), null, "CREDIT_NOTE", "10.00", today(), null, null, null)))
                        .isInstanceOf(InvalidPaymentsValueException.class);
        assertThatThrownBy(() -> requestCreditRefund().request(i.pay().accountant(), request(), "rq-bad", i.pay().student(0),
                guardian, "CREDIT_NOTE", "10.00", WHY)).isInstanceOf(InvalidPaymentsValueException.class);
        var listed = listPayments().list(i.pay().accountant(), request(),
                new PaymentFilter(i.pay().student(0), null, "CREDIT_NOTE", null, null, null),
                PageRequest.of(0, 50, null, PaymentFilter.SORT_FIELDS, "registeredAt", false));
        assertThat(listed.items()).hasSize(1);
        assertThat(listed.items().getFirst().method()).isEqualTo("CREDIT_NOTE");
        assertThat(getPayment().get(i.pay().accountant(), request(), listed.items().getFirst().id()).method())
                .isEqualTo("CREDIT_NOTE");
    }

    private List<Object> race(int threads, IntFunction<Object> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            CountDownLatch ready = new CountDownLatch(threads);
            CountDownLatch go = new CountDownLatch(1);
            List<Future<Object>> futures = new ArrayList<>();
            for (int n = 0; n < threads; n++) {
                int index = n;
                Callable<Object> call = () -> {
                    ready.countDown();
                    go.await();
                    try {
                        return task.apply(index);
                    } catch (RuntimeException e) {
                        return e;
                    }
                };
                futures.add(pool.submit(call));
            }
            ready.await();
            go.countDown();
            List<Object> results = new ArrayList<>();
            for (Future<Object> future : futures) {
                results.add(future.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }
}
