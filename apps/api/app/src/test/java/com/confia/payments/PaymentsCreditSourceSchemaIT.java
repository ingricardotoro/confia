package com.confia.payments;

import static com.confia.invoicing.FiscalDocumentSql.creditNote;
import static com.confia.invoicing.FiscalDocumentSql.documentColumns;
import static com.confia.invoicing.FiscalDocumentSql.insert;
import static com.confia.invoicing.FiscalDocumentSql.noteLine;
import static com.confia.invoicing.FiscalDocumentSql.takeNumber;
import static com.confia.invoicing.FiscalDocumentSql.update;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.invoicing.FiscalDocumentSql;
import com.confia.invoicing.FiscalDocumentSql.Invoice;
import com.confia.invoicing.FiscalDocumentSql.Range;
import com.confia.invoicing.InvoicingFixture;
import com.confia.invoicing.application.InvoiceView;
import com.confia.payments.application.PaymentDetail;
import com.confia.support.SharedPostgresContainer;
import com.confia.support.StaffRoleFixtures;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The credit that a credit note leaves, as a row of {@code payments_payment} of source {@code credit_note} (V54,
 * docs/cortes/invoicing-credit-notes.md), against a real PostgreSQL: it is born confirmed, posted by the CREDIT_NOTE transaction of
 * the ledger that names its note, credited to the sub-account of the student, and the existing flows can apply it; and the
 * database refuses it for cash, a bank transfer, a decision, a reversal, an invoice and any later change, and refuses a CREDIT_NOTE
 * transaction that no credit row claims. The payments that exist keep their source {@code payment} and every rule they had.
 * Institutions, people, amounts and accounts are fictional; the type code and the reasons of the note are PROVISIONAL (risk R02).
 */
class PaymentsCreditSourceSchemaIT extends InvoicingFixture {

    private static final String ALL_IMMEDIATE = "set constraints all immediate";

    private interface SqlAction {
        void run() throws SQLException;
    }

    /** An institution with one student that paid 1,650.00 in cash and has the invoice of that payment (both committed). */
    private record Invoiced(Pay pay, UUID student, UUID payment, Invoice invoice, UUID actor) {
    }

    private Invoiced invoiced() throws SQLException {
        Pay pay = seedInvoicing(2);
        PaymentDetail payment = cashPaymentOf(pay, 0, "1650.00");
        InvoiceView view = issueInvoice().issue(pay.cashier(), request(), "inv-" + UUID.randomUUID(), payment.id(), EST, POINT);
        UUID line = UUID.fromString(text(pay, "select id::text from invoicing_fiscal_document_line where document_id = ?",
                view.id()));
        UUID charge = UUID.fromString(text(pay, "select charge_id::text from invoicing_fiscal_document_line where id = ?",
                line));
        return new Invoiced(pay, pay.student(0), payment.id(), new Invoice(view.id(), line, charge, payment.id()),
                pay.accountant().accountId());
    }

    private static SQLException rejected(Connection connection, SqlAction statement) throws SQLException {
        Savepoint before = connection.setSavepoint();
        try {
            statement.run();
        } catch (SQLException e) {
            connection.rollback(before);
            return e;
        }
        throw new AssertionError("the database accepted a statement it had to refuse");
    }

    private static void assertRefused(Connection c, String sqlState, String text, SqlAction statement) throws SQLException {
        SQLException e = rejected(c, statement);
        assertThat(e.getSQLState()).isEqualTo(sqlState);
        assertThat(e.getMessage()).contains(text);
    }

    private static Map<String, Object> with(Map<String, Object> base, Object... overrides) {
        Map<String, Object> copy = new LinkedHashMap<>(base);
        for (int i = 0; i < overrides.length; i += 2) {
            copy.put((String) overrides[i], overrides[i + 1]);
        }
        return copy;
    }

    private static Connection owner(Invoiced i) throws SQLException {
        Connection c = StaffRoleFixtures.ownerTransaction(i.pay().institution());
        update(c, "select set_config('app.actor_id', ?, true)", i.actor().toString());
        return c;
    }

    /** A credit note of the whole invoice (1,500.00 + 150.00 of tax), number 1 of a range of its own. */
    private static UUID creditNoteOf(Connection c, Invoiced i, Range notes, long sequence) throws SQLException {
        UUID note = creditNote(c, i.pay().institution(), notes, sequence, i.invoice(), "1500.00", "0.00", "150.00");
        noteLine(c, i.pay().institution(), note, 1, i.invoice(), "1500.00", "0.00", "150.00", "1650.00");
        return note;
    }

    /**
     * The CREDIT_NOTE transaction of the ledger: it debits the revenue and credits the receivable sub-account of the student, for
     * the amount given, and names the note as its source in the module given.
     */
    private UUID posting(Connection c, Invoiced i, UUID student, UUID source, String module, String amount, LocalDate day,
            String kind) throws SQLException {
        UUID tx = UUID.randomUUID();
        UUID institution = i.pay().institution();
        UUID studentAccount = UUID.fromString(text(i.pay(),
                "select id::text from ledger_student_account where institution_id = ? and student_id = ? and currency = 'HNL'",
                institution, student));
        update(c, """
                insert into ledger_transaction (institution_id, id, kind, effective_on, posting_xid, source_module,
                    source_ref_id, idempotency_key, payload_hash, created_by)
                values (?, ?, ?, ?, 0, ?, ?, ?, ?, ?)
                """, institution, tx, kind, day, module, source, "test:credit-note:" + tx, "c".repeat(64), i.actor());
        update(c, """
                insert into ledger_entry (institution_id, id, transaction_id, line_number, account_id, student_account_id,
                    side, amount, currency)
                values (?, ?, ?, 1, ?, null, 'DEBIT', ?, 'HNL')
                """, institution, UUID.randomUUID(), tx, i.pay().env().revenue(), new BigDecimal(amount));
        update(c, """
                insert into ledger_entry (institution_id, id, transaction_id, line_number, account_id, student_account_id,
                    side, amount, currency)
                values (?, ?, ?, 2, ?, ?, 'CREDIT', ?, 'HNL')
                """, institution, UUID.randomUUID(), tx, i.pay().env().receivable(), studentAccount, new BigDecimal(amount));
        return tx;
    }

    private static Map<String, Object> creditRow(Invoiced i, UUID student, UUID note, UUID tx, String amount, LocalDate day) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("institution_id", i.pay().institution());
        row.put("id", UUID.randomUUID());
        row.put("student_id", student);
        row.put("method", "CREDIT_NOTE");
        row.put("status", "confirmed");
        row.put("amount", new BigDecimal(amount));
        row.put("currency", "HNL");
        row.put("received_on", day);
        row.put("ledger_transaction_id", tx);
        row.put("registered_by", i.actor());
        row.put("request_key", "credit-note:" + UUID.randomUUID());
        row.put("request_hash", "d".repeat(64));
        row.put("source_kind", "credit_note");
        row.put("credit_note_id", note);
        return row;
    }

    private static void prove(Connection c) throws SQLException {
        update(c, ALL_IMMEDIATE);
    }

    private static void deferAgain(Connection c) throws SQLException {
        update(c, "set constraints all deferred");
    }

    private static long count(Connection c, String sql, Object... parameters) throws SQLException {
        try (java.sql.PreparedStatement s = c.prepareStatement(sql)) {
            for (int p = 0; p < parameters.length; p++) {
                s.setObject(p + 1, parameters[p]);
            }
            try (ResultSet rows = s.executeQuery()) {
                rows.next();
                return rows.getLong(1);
            }
        }
    }

    // --- The credit that is right ---

    @Test
    void theCreditOfANoteIsAConfirmedRowPostedByItsCreditNoteTransactionThatTheExistingFlowsApply() throws SQLException {
        Invoiced i = invoiced();
        LocalDate today = todayInHonduras();
        UUID institution = i.pay().institution();
        UUID creditId;
        try (Connection c = owner(i)) {
            Range notes = FiscalDocumentSql.activeRange(c, institution, "credit_note", 1, 100, EST, POINT);
            UUID note = creditNoteOf(c, i, notes, 1);
            update(c, "update invoicing_fiscal_document set status = 'credited' where institution_id = ? and id = ?",
                    institution, i.invoice().id());
            UUID tx = posting(c, i, i.student(), note, "invoicing", "1650.00", today, "CREDIT_NOTE");
            Map<String, Object> row = creditRow(i, i.student(), note, tx, "1650.00", today);
            insert(c, "payments_payment", row);
            creditId = (UUID) row.get("id");
            prove(c);

            // The credit is applied by the rows the existing flows write: an allocation to a charge of the student.
            UUID march = UUID.fromString(text(i.pay(), "select id::text from charges_charge c where institution_id = ? "
                    + "and student_id = ? and not exists (select 1 from payments_payment_allocation a where a.charge_id = c.id) "
                    + "limit 1", institution, i.student()));
            update(c, "insert into payments_payment_allocation (institution_id, id, payment_id, charge_id, amount, currency) "
                    + "values (?, ?, ?, ?, 100.00, 'HNL')", institution, UUID.randomUUID(), creditId, march);
            assertThat(count(c, "select count(*) from payments_payment_allocation where payment_id = ?", creditId)).isOne();
            c.commit();
        }
        // The rows that existed keep their source and no credit note id.
        assertThat(text(i.pay(), "select source_kind || ':' || coalesce(credit_note_id::text, '-') from payments_payment "
                + "where id = ?", i.payment())).isEqualTo("payment:-");
        assertThat(text(i.pay(), "select source_kind || ':' || method || ':' || status from payments_payment where id = ?",
                creditId)).isEqualTo("credit_note:CREDIT_NOTE:confirmed");
        // The credit is not cash: no session, no movement.
        assertThat(text(i.pay(), "select coalesce(cash_session_id::text, '-') || coalesce(cash_movement_id::text, '-') "
                + "from payments_payment where id = ?", creditId)).isEqualTo("--");

        // Another institution sees none of it.
        try (Connection admin = SharedPostgresContainer.connectionAs("confia_admin_app")) {
            admin.setAutoCommit(false);
            StaffRoleFixtures.fixInstitution(admin, UUID.randomUUID());
            assertThat(count(admin, "select count(*) from payments_payment where source_kind = 'credit_note'")).isZero();
            StaffRoleFixtures.fixInstitution(admin, institution);
            assertThat(count(admin, "select count(*) from payments_payment where source_kind = 'credit_note'")).isOne();
            admin.rollback();
        }
    }

    // --- What the row must be ---

    @Test
    void aCreditRowHasTheShapeOfACreditAndNeverTheOneOfCashOrATransfer() throws SQLException {
        Invoiced i = invoiced();
        LocalDate today = todayInHonduras();
        UUID institution = i.pay().institution();
        try (Connection c = owner(i)) {
            Range notes = FiscalDocumentSql.activeRange(c, institution, "credit_note", 1, 100, EST, POINT);
            UUID note = creditNoteOf(c, i, notes, 1);
            UUID tx = posting(c, i, i.student(), note, "invoicing", "1650.00", today, "CREDIT_NOTE");
            Map<String, Object> good = creditRow(i, i.student(), note, tx, "1650.00", today);

            for (Map<String, Object> bad : List.of(
                    with(good, "credit_note_id", null),
                    with(good, "source_kind", "payment"),
                    with(good, "method", "CASH"),
                    with(good, "method", "BANK_TRANSFER", "reference", "REF-0001", "bank_name", "BAC"),
                    with(good, "status", "declared"),
                    with(good, "reference", "REF-0001"),
                    with(good, "bank_name", "BAC"),
                    with(good, "guardian_id", UUID.randomUUID()),
                    with(good, "cash_session_id", UUID.randomUUID()),
                    with(good, "cash_movement_id", UUID.randomUUID()),
                    with(good, "ledger_transaction_id", null),
                    with(good, "source_kind", "bogus"))) {
                SQLException e = rejected(c, () -> insert(c, "payments_payment", bad));
                assertThat(e.getSQLState()).as(bad.toString()).isEqualTo("23514");
            }
            // A payment of the existing kinds never names a note, and no existing payment is a credit.
            Map<String, Object> cashWithNote = with(creditRow(i, i.student(), note, tx, "1650.00", today), "method", "CASH",
                    "source_kind", "payment");
            assertThat(rejected(c, () -> insert(c, "payments_payment", cashWithNote)).getSQLState()).isEqualTo("23514");

            insert(c, "payments_payment", good);
            // One credit per note.
            UUID second = posting(c, i, i.student(), note, "invoicing", "1650.00", today, "CREDIT_NOTE");
            assertRefused(c, "23505", "payments_payment_credit_note_uq",
                    () -> insert(c, "payments_payment", creditRow(i, i.student(), note, second, "1650.00", today)));
            c.rollback();
        }
    }

    @Test
    void aCreditRowNamesANoteOfTheSameAmountAndDayAndATransactionThatPostsExactlyThatToTheStudent() throws SQLException {
        Invoiced i = invoiced();
        LocalDate today = todayInHonduras();
        UUID institution = i.pay().institution();
        try (Connection c = owner(i)) {
            Range notes = FiscalDocumentSql.activeRange(c, institution, "credit_note", 1, 100, EST, POINT);
            UUID note = creditNoteOf(c, i, notes, 1);
            UUID tx = posting(c, i, i.student(), note, "invoicing", "1650.00", today, "CREDIT_NOTE");

            // The note: it must exist, be a credit note and be for the amount of the row.
            assertRefused(c, "23514", "names a credit note", () -> insert(c, "payments_payment",
                    creditRow(i, i.student(), UUID.randomUUID(), tx, "1650.00", today)));
            assertRefused(c, "23514", "names a credit note", () -> insert(c, "payments_payment",
                    creditRow(i, i.student(), i.invoice().id(), tx, "1650.00", today)));
            UUID smaller = posting(c, i, i.student(), note, "invoicing", "1649.99", today, "CREDIT_NOTE");
            assertRefused(c, "23514", "amount of its credit note", () -> insert(c, "payments_payment",
                    creditRow(i, i.student(), note, smaller, "1649.99", today)));
            // The day of the note, in Honduras.
            UUID yesterday = posting(c, i, i.student(), note, "invoicing", "1650.00", today.minusDays(1), "CREDIT_NOTE");
            assertRefused(c, "23514", "day of its credit note", () -> insert(c, "payments_payment",
                    creditRow(i, i.student(), note, yesterday, "1650.00", today.minusDays(1))));

            // The transaction: a CREDIT_NOTE of invoicing that names this note, for this amount, to this student.
            UUID another = posting(c, i, i.student(), UUID.randomUUID(), "invoicing", "1650.00", today, "CREDIT_NOTE");
            assertRefused(c, "23514", "CREDIT_NOTE transaction", () -> insert(c, "payments_payment",
                    creditRow(i, i.student(), note, another, "1650.00", today)));
            UUID asPayment = posting(c, i, i.student(), note, "invoicing", "1650.00", today, "PAYMENT");
            assertRefused(c, "23514", "CREDIT_NOTE transaction", () -> insert(c, "payments_payment",
                    creditRow(i, i.student(), note, asPayment, "1650.00", today)));
            assertRefused(c, "23514", "CREDIT_NOTE transaction", () -> insert(c, "payments_payment",
                    creditRow(i, i.student(), note, UUID.randomUUID(), "1650.00", today)));
            // A row of 1,000.00 over a posting of 1,650.00: the sub-account of the student is credited for something else.
            assertRefused(c, "23514", "amount of its credit note", () -> insert(c, "payments_payment",
                    creditRow(i, i.student(), note, tx, "1000.00", today)));
            // Another student than the one credited.
            assertRefused(c, "23514", "CREDIT_NOTE transaction", () -> insert(c, "payments_payment",
                    creditRow(i, i.pay().student(1), note, tx, "1650.00", today)));
            c.rollback();
        }
    }

    // --- What a credit is never ---

    @Test
    void aCreditIsNeverReversedDecidedChangedNorInvoiced() throws SQLException {
        Invoiced i = invoiced();
        LocalDate today = todayInHonduras();
        UUID institution = i.pay().institution();
        try (Connection c = owner(i)) {
            Range notes = FiscalDocumentSql.activeRange(c, institution, "credit_note", 1, 100, EST, POINT);
            UUID note = creditNoteOf(c, i, notes, 1);
            UUID tx = posting(c, i, i.student(), note, "invoicing", "1650.00", today, "CREDIT_NOTE");
            Map<String, Object> row = creditRow(i, i.student(), note, tx, "1650.00", today);
            insert(c, "payments_payment", row);
            UUID credit = (UUID) row.get("id");

            // No request to reverse it, and no status or any other column moves.
            assertRefused(c, "23514", "never reversed", () -> update(c, """
                    insert into payments_payment_reversal_request (institution_id, id, payment_id, student_id, amount, currency,
                        reason, requested_by, request_key, request_hash)
                    values (?, ?, ?, ?, 1650.00, 'HNL', 'Una razon de mas de veinte caracteres', ?, ?, ?)
                    """, institution, UUID.randomUUID(), credit, i.student(), i.actor(), "rr-" + UUID.randomUUID(), "e".repeat(64)));
            for (String change : List.of("status = 'reversed'", "status = 'declared'", "amount = 1.00",
                    "credit_note_id = gen_random_uuid()", "source_kind = 'payment'", "ledger_transaction_id = gen_random_uuid()")) {
                SQLException e = rejected(c, () -> update(c, "update payments_payment set " + change + " where id = ?", credit));
                assertThat(e.getSQLState()).as(change).isEqualTo("23001");
            }
            // A payment of the existing kinds cannot become a credit either.
            assertRefused(c, "23001", "source", () -> update(c,
                    "update payments_payment set source_kind = 'credit_note' where id = ?", i.payment()));
            assertRefused(c, "23001", "append-only", () -> update(c, "delete from payments_payment where id = ?", credit));

            // No decision (confirm or reject) of a credit: only a declared transfer is decided.
            assertRefused(c, "23514", "only a declared transfer", () -> update(c, """
                    insert into payments_payment_decision (institution_id, id, payment_id, decision, reason, decided_by,
                        request_key, request_hash)
                    values (?, ?, ?, 'rejected', 'Una razon de mas de veinte caracteres', ?, ?, ?)
                    """, institution, UUID.randomUUID(), credit, UUID.randomUUID(), "dd-" + UUID.randomUUID(), "e".repeat(64)));

            // No invoice of it, whoever writes the invoice; the invoice of a payment of the existing kinds is unaffected.
            Range invoices = FiscalDocumentSql.activeRange(c, institution, "invoice", 1, 100);
            takeNumber(c, institution, invoices, 1);
            Map<String, Object> invoice = documentColumns(institution, UUID.randomUUID(), invoices, 1, credit, "100.00", "0.00",
                    "15.00");
            assertRefused(c, "23514", "never invoiced", () -> insert(c, "invoicing_fiscal_document", invoice));
            insert(c, "invoicing_fiscal_document", with(invoice, "payment_id", UUID.randomUUID()));
            c.rollback();
        }
    }

    @Test
    void aCreditNoteTransactionNobodyClaimsNeverCommitsAndOnlyInvoicingPostsOne() throws SQLException {
        Invoiced i = invoiced();
        LocalDate today = todayInHonduras();
        UUID institution = i.pay().institution();
        try (Connection c = owner(i)) {
            Range notes = FiscalDocumentSql.activeRange(c, institution, "credit_note", 1, 100, EST, POINT);
            UUID note = creditNoteOf(c, i, notes, 1);
            update(c, "update invoicing_fiscal_document set status = 'credited' where institution_id = ? and id = ?",
                    institution, i.invoice().id());
            posting(c, i, i.student(), note, "invoicing", "1650.00", today, "CREDIT_NOTE");
            assertRefused(c, "23514", "claimed by the credit of a credit note", () -> {
                deferAgain(c);
                // Only the claim of the posting is under test; the document side (V55) has its own tests below.
                update(c, "set constraints payments_credit_note_posting_is_claimed_trg immediate");
            });
            deferAgain(c);
            c.rollback();
        }
        try (Connection c = owner(i)) {
            Range notes = FiscalDocumentSql.activeRange(c, institution, "credit_note", 1, 100, EST, POINT);
            UUID note = creditNoteOf(c, i, notes, 1);
            // From another module, a CREDIT_NOTE is refused when it is written, claimed or not.
            assertThatThrownBy(() -> posting(c, i, i.student(), note, "charges", "1650.00", today, "CREDIT_NOTE"))
                    .isInstanceOfSatisfying(SQLException.class, e -> {
                        assertThat(e.getSQLState()).isEqualTo("23514");
                        assertThat(e.getMessage()).contains("only invoicing posts a CREDIT_NOTE");
                    });
        }
    }

    @Test
    void theCommittedPostingOfACreditNoteIsNeverReversedBySomeoneElseEvenFromInvoicing() throws SQLException {
        Invoiced i = invoiced();
        LocalDate today = todayInHonduras();
        UUID institution = i.pay().institution();
        UUID tx;
        try (Connection c = owner(i)) {
            Range notes = FiscalDocumentSql.activeRange(c, institution, "credit_note", 1, 100, EST, POINT);
            UUID note = creditNoteOf(c, i, notes, 1);
            update(c, "update invoicing_fiscal_document set status = 'credited' where institution_id = ? and id = ?",
                    institution, i.invoice().id());
            tx = posting(c, i, i.student(), note, "invoicing", "1650.00", today, "CREDIT_NOTE");
            insert(c, "payments_payment", creditRow(i, i.student(), note, tx, "1650.00", today));
            c.commit();
        }
        String before = text(i.pay(), "select md5(coalesce(string_agg(t::text, ',' order by id), '') || (select coalesce(string_agg("
                + "e::text, ',' order by id), '') from ledger_entry e where institution_id = ?) || (select coalesce(string_agg(p::text,"
                + " ',' order by id), '') from payments_payment p where institution_id = ?)) from ledger_transaction t "
                + "where institution_id = ?", institution, institution, institution);
        try (Connection admin = SharedPostgresContainer.connectionAs("confia_admin_app")) {
            admin.setAutoCommit(false);
            StaffRoleFixtures.fixInstitution(admin, institution);
            update(admin, "select set_config('app.actor_id', ?, true)", i.actor().toString());
            UUID reversal = UUID.randomUUID();
            assertRefused(admin, "23514", "never reversed", () -> update(admin, """
                    insert into ledger_transaction (institution_id, id, kind, effective_on, posting_xid, source_module,
                        source_ref_id, reverses_transaction_id, reason, idempotency_key, payload_hash, created_by)
                    values (?, ?, 'REVERSAL', ?, 0, 'invoicing', ?, ?, 'Reverso de una nota de credito de prueba', ?, ?, ?)
                    """, institution, reversal, today, UUID.randomUUID(), tx, "test:reversal:" + reversal, "c".repeat(64),
                    i.actor()));
            admin.rollback();
        }
        assertThat(text(i.pay(), "select md5(coalesce(string_agg(t::text, ',' order by id), '') || (select coalesce(string_agg("
                + "e::text, ',' order by id), '') from ledger_entry e where institution_id = ?) || (select coalesce(string_agg(p::text,"
                + " ',' order by id), '') from payments_payment p where institution_id = ?)) from ledger_transaction t "
                + "where institution_id = ?", institution, institution, institution)).isEqualTo(before);
        assertThat(text(i.pay(), "select status from payments_payment where ledger_transaction_id = ?", tx))
                .isEqualTo("confirmed");
    }

    // --- The document side (V55): a credit note never commits without the ledger transaction and the credit it leaves ---

    private static final String DOCUMENT_CHECK = "set constraints invoicing_credit_note_has_its_credit_trg immediate";

    @Test
    void aCreditNoteNeverCommitsWithoutItsLedgerTransactionAndItsCredit() throws SQLException {
        Invoiced i = invoiced();
        LocalDate today = todayInHonduras();
        UUID institution = i.pay().institution();
        try (Connection c = owner(i)) {
            Range notes = FiscalDocumentSql.activeRange(c, institution, "credit_note", 1, 100, EST, POINT);
            UUID note = creditNoteOf(c, i, notes, 1);
            update(c, "update invoicing_fiscal_document set status = 'credited' where institution_id = ? and id = ?",
                    institution, i.invoice().id());

            // Nothing at all: no ledger transaction and no credit row.
            assertRefused(c, "23514", "a credit note leaves its credit", () -> {
                deferAgain(c);
                update(c, DOCUMENT_CHECK);
            });
            deferAgain(c);

            // The ledger transaction without the credit row that claims it is refused by the document side as well.
            posting(c, i, i.student(), note, "invoicing", "1650.00", today, "CREDIT_NOTE");
            assertRefused(c, "23514", "a credit note leaves its credit", () -> {
                deferAgain(c);
                update(c, DOCUMENT_CHECK);
            });
            deferAgain(c);
            c.rollback();
        }
        assertThat(text(i.pay(), "select count(*)::text from invoicing_fiscal_document where institution_id = ? "
                + "and document_type = 'credit_note'", institution)).isEqualTo("0");
    }

    @Test
    void aCreditNoteWithItsLedgerTransactionAndItsCreditCommits() throws SQLException {
        Invoiced i = invoiced();
        LocalDate today = todayInHonduras();
        UUID institution = i.pay().institution();
        UUID note;
        try (Connection c = owner(i)) {
            Range notes = FiscalDocumentSql.activeRange(c, institution, "credit_note", 1, 100, EST, POINT);
            note = creditNoteOf(c, i, notes, 1);
            update(c, "update invoicing_fiscal_document set status = 'credited' where institution_id = ? and id = ?",
                    institution, i.invoice().id());
            UUID tx = posting(c, i, i.student(), note, "invoicing", "1650.00", today, "CREDIT_NOTE");
            insert(c, "payments_payment", creditRow(i, i.student(), note, tx, "1650.00", today));
            update(c, DOCUMENT_CHECK);
            c.commit();
        }
        assertThat(text(i.pay(), "select count(*)::text from payments_payment where credit_note_id = ?", note)).isEqualTo("1");
    }

    @Test
    void theCreditOfANoteIsAlwaysOfTheStudentOfThePaymentOfItsInvoice() throws SQLException {
        Invoiced i = invoiced();
        LocalDate today = todayInHonduras();
        UUID institution = i.pay().institution();
        UUID otherStudent = i.pay().student(1);
        try (Connection c = owner(i)) {
            Range notes = FiscalDocumentSql.activeRange(c, institution, "credit_note", 1, 100, EST, POINT);
            UUID note = creditNoteOf(c, i, notes, 1);
            update(c, "update invoicing_fiscal_document set status = 'credited' where institution_id = ? and id = ?",
                    institution, i.invoice().id());
            // The ledger transaction and the credit row agree with each other, on the sub-account of ANOTHER student.
            UUID tx = posting(c, i, otherStudent, note, "invoicing", "1650.00", today, "CREDIT_NOTE");
            insert(c, "payments_payment", creditRow(i, otherStudent, note, tx, "1650.00", today));
            assertRefused(c, "23514", "student of the payment of its invoice", () -> {
                deferAgain(c);
                update(c, DOCUMENT_CHECK);
            });
            deferAgain(c);
            c.rollback();
        }
    }

    @Test
    void theRowsThatExistedAreUnaffectedAndStillFollowTheirOwnRules() throws SQLException {
        Invoiced i = invoiced();
        UUID institution = i.pay().institution();
        // A cash payment keeps its session and movement and a transfer its bank and reference: the new columns changed nothing.
        PaymentDetail transfer = registerPayment().register(i.pay().cashier(), request(), "tr-" + UUID.randomUUID(),
                transfer(i.student(), "100.00", "REF-" + UUID.randomUUID().toString().substring(0, 8)));
        assertThat(text(i.pay(), "select string_agg(method || ':' || source_kind, ',' order by method) from payments_payment "
                + "where institution_id = ?", institution)).isEqualTo("BANK_TRANSFER:payment,CASH:payment");
        assertThat(transfer.id()).isNotNull();
        // A payment of an existing kind is still refused when it claims no session, as before.
        try (Connection c = owner(i)) {
            Map<String, Object> cash = creditRow(i, i.student(), null, UUID.randomUUID(), "10.00", todayInHonduras());
            assertThat(rejected(c, () -> insert(c, "payments_payment",
                    with(cash, "source_kind", "payment", "method", "CASH", "credit_note_id", null))).getSQLState())
                    .isEqualTo("23514");
            c.rollback();
        }
    }
}
