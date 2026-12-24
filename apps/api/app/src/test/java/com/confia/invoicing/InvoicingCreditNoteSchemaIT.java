package com.confia.invoicing;

import static com.confia.invoicing.FiscalDocumentSql.activeRange;
import static com.confia.invoicing.FiscalDocumentSql.creditNote;
import static com.confia.invoicing.FiscalDocumentSql.documentColumns;
import static com.confia.invoicing.FiscalDocumentSql.insert;
import static com.confia.invoicing.FiscalDocumentSql.invoice;
import static com.confia.invoicing.FiscalDocumentSql.markCredited;
import static com.confia.invoicing.FiscalDocumentSql.noteLine;
import static com.confia.invoicing.FiscalDocumentSql.takeNumber;
import static com.confia.invoicing.FiscalDocumentSql.update;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.invoicing.FiscalDocumentSql.Invoice;
import com.confia.invoicing.FiscalDocumentSql.Range;
import com.confia.support.CommittingPostgresIntegrationTest;
import com.confia.support.SharedPostgresContainer;
import com.confia.support.StaffRoleFixtures;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * The credit note in the tables of the fiscal documents (V53, docs/cortes/invoicing-credit-notes.md) against a real PostgreSQL:
 * its reference to the invoice and its reason, the lines that credit lines of that invoice only, INV-29 (what the notes credit of
 * a line never exceeds the line, proven at commit, also for two notes of one transaction, across transactions and under
 * concurrency), the forward move of the status of the invoice to {@code credited} with a note of it and nothing else, the number
 * from a range of notes, the privileges of the application role and the row-level security. The reasons, the type code and the
 * amounts are PROVISIONAL values pending the accountant (risk R02). Rejections run as {@code confia_owner}, which holds every
 * privilege, so what refuses the row is the constraint or the trigger under test.
 */
class InvoicingCreditNoteSchemaIT extends CommittingPostgresIntegrationTest {

    private interface SqlAction {
        void run() throws SQLException;
    }

    /** An institution with a range of invoices, a range of notes and one invoice of 100.00 + 15.00 tax (number 1). */
    private record Setup(UUID institution, Range invoices, Range notes, Invoice invoice) {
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

    private static long count(Connection c, String sql) throws SQLException {
        try (ResultSet rows = c.createStatement().executeQuery(sql)) {
            rows.next();
            return rows.getLong(1);
        }
    }

    private static String textOf(Connection c, String sql) throws SQLException {
        try (ResultSet rows = c.createStatement().executeQuery(sql)) {
            rows.next();
            return rows.getString(1);
        }
    }

    private static void prove(Connection c) throws SQLException {
        update(c, "set constraints all immediate");
    }

    private static void deferAgain(Connection c) throws SQLException {
        update(c, "set constraints all deferred");
    }

    private static Map<String, Object> with(Map<String, Object> base, Object... overrides) {
        Map<String, Object> copy = new LinkedHashMap<>(base);
        for (int i = 0; i < overrides.length; i += 2) {
            copy.put((String) overrides[i], overrides[i + 1]);
        }
        return copy;
    }

    private static Setup setup(Connection owner, UUID institution) throws SQLException {
        FiscalDocumentSql.seedCreditLedger(owner, institution);
        Range invoices = activeRange(owner, institution, "invoice", 1, 1000);
        Range notes = activeRange(owner, institution, "credit_note", 1, 1000, invoices.establishment(), invoices.point());
        return new Setup(institution, invoices, notes, invoice(owner, institution, invoices, 1, UUID.randomUUID()));
    }

    /** A note of the invoice with one line, the amounts given as base, discount and tax (the line total follows). */
    private static UUID note(Connection c, Setup s, long sequence, String base, String discount, String tax)
            throws SQLException {
        UUID id = creditNote(c, s.institution(), s.notes(), sequence, s.invoice(), base, discount, tax);
        String total = new java.math.BigDecimal(base).subtract(new java.math.BigDecimal(discount))
                .add(new java.math.BigDecimal(tax)).toPlainString();
        noteLine(c, s.institution(), id, 1, s.invoice(), base, discount, tax, total);
        FiscalDocumentSql.leaveCredit(c, s.institution(), id);
        return id;
    }

    // --- The note that is right ---

    @Test
    void aCreditNoteOfAnInvoiceIsAcceptedWithItsLinesAndTheInvoiceMovesToCredited() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            UUID note = note(owner, s, 1, "50.00", "0.00", "7.50");
            markCredited(owner, institution, s.invoice());
            prove(owner);

            assertThat(count(owner, "select count(*) from invoicing_fiscal_document where document_type = 'credit_note'"))
                    .isEqualTo(1);
            assertThat(textOf(owner, "select original_document_id::text from invoicing_fiscal_document where id = '" + note
                    + "'")).isEqualTo(s.invoice().id().toString());
            assertThat(textOf(owner, "select credit_reason_code from invoicing_fiscal_document where id = '" + note + "'"))
                    .isEqualTo("amount_error");
            assertThat(textOf(owner, "select status from invoicing_fiscal_document where id = '" + s.invoice().id() + "'"))
                    .isEqualTo("credited");
            owner.rollback();
        }
    }

    // --- The shape: the reference to the invoice and the reason ---

    @Test
    void aCreditNoteNamesItsInvoiceAndAReasonOfTheCatalogAndNothingElseDoes() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            takeNumber(owner, institution, s.notes(), 1);
            Map<String, Object> good = documentColumns(institution, UUID.randomUUID(), s.notes(), 1, s.invoice().payment(),
                    "50.00", "0.00", "7.50");
            good.put("original_document_id", s.invoice().id());
            good.put("credit_reason_code", "amount_error");

            // The guard answers first for a note without an invoice (it reads it); the table check holds for the rest.
            assertRefused(owner, "23514", "corrects an invoice of the institution", () -> insert(owner,
                    "invoicing_fiscal_document", with(good, "original_document_id", null)));
            assertRefused(owner, "23514", "corrects an invoice of the institution", () -> insert(owner,
                    "invoicing_fiscal_document", with(good, "original_document_id", good.get("id"))));
            for (Map<String, Object> bad : java.util.List.of(
                    with(good, "credit_reason_code", null),
                    with(good, "credit_reason_code", "because"),
                    with(good, "credit_reason_code", "other"),
                    with(good, "credit_reason_code", "other", "credit_reason_text", "   "),
                    with(good, "credit_reason_text", "  "))) {
                assertRefused(owner, "23514", "invoicing_fiscal_document_credit_shape_chk", () -> insert(owner,
                        "invoicing_fiscal_document", bad));
            }

            // The column holds 500 characters: more does not even reach the check.
            assertRefused(owner, "22001", "value too long", () -> insert(owner, "invoicing_fiscal_document",
                    with(good, "credit_reason_text", "x".repeat(501))));

            // An invoice is not a correction of anything, whichever column says it.
            Range invoices = s.invoices();
            takeNumber(owner, institution, invoices, 2);
            Map<String, Object> invoice = documentColumns(institution, UUID.randomUUID(), invoices, 2, UUID.randomUUID(),
                    "100.00", "0.00", "15.00");
            for (Map<String, Object> bad : java.util.List.of(with(invoice, "original_document_id", s.invoice().id()),
                    with(invoice, "credit_reason_code", "other", "credit_reason_text", "x"),
                    with(invoice, "credit_reason_text", "x"))) {
                assertRefused(owner, "23514", "invoicing_fiscal_document_credit_shape_chk", () -> insert(owner,
                        "invoicing_fiscal_document", bad));
            }

            // Every reason of the provisional catalog is accepted, with the text required for «other».
            for (String reason : java.util.List.of("amount_error", "concept_error", "later_scholarship_or_discount",
                    "payment_refund")) {
                Savepoint attempt = owner.setSavepoint();
                insert(owner, "invoicing_fiscal_document", with(good, "credit_reason_code", reason));
                owner.rollback(attempt);
            }
            insert(owner, "invoicing_fiscal_document",
                    with(good, "credit_reason_code", "other", "credit_reason_text", "Duplicate enrollment fee"));
            owner.rollback();
        }
    }

    // --- The guard of the document: what the note must agree with in its invoice ---

    @Test
    void aCreditNoteCorrectsAnInvoiceOfTheInstitutionWithItsPaymentAndCurrencyByAnotherPersonAfterIt() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            takeNumber(owner, institution, s.notes(), 1);
            Map<String, Object> good = documentColumns(institution, UUID.randomUUID(), s.notes(), 1, s.invoice().payment(),
                    "50.00", "0.00", "7.50");
            good.put("original_document_id", s.invoice().id());
            good.put("credit_reason_code", "amount_error");

            assertRefused(owner, "23514", "corrects an invoice of the institution", () -> insert(owner,
                    "invoicing_fiscal_document", with(good, "original_document_id", UUID.randomUUID())));
            assertRefused(owner, "23514", "carries the payment and the currency", () -> insert(owner,
                    "invoicing_fiscal_document", with(good, "payment_id", UUID.randomUUID())));
            assertRefused(owner, "23514", "carries the payment and the currency", () -> insert(owner,
                    "invoicing_fiscal_document", with(good, "currency", "USD")));
            assertRefused(owner, "23514", "never credits it", () -> insert(owner, "invoicing_fiscal_document",
                    with(good, "issued_by", FiscalDocumentSql.INVOICE_ISSUER)));
            assertRefused(owner, "23514", "before its invoice", () -> insert(owner, "invoicing_fiscal_document",
                    with(good, "issued_at", OffsetDateTime.now().minusDays(1))));

            // A note is not credited again: its original has to be an invoice.
            insert(owner, "invoicing_fiscal_document", good);
            insert(owner, "invoicing_fiscal_document_line", with(
                    FiscalDocumentSql.lineColumns(institution, (UUID) good.get("id"), 1, s.invoice().chargeId(), "50.00",
                            "0.00", "7.50", "57.50"), "original_line_id", s.invoice().lineId()));
            takeNumber(owner, institution, s.notes(), 2);
            Map<String, Object> ofANote = documentColumns(institution, UUID.randomUUID(), s.notes(), 2, s.invoice().payment(),
                    "10.00", "0.00", "1.50");
            ofANote.put("original_document_id", good.get("id"));
            ofANote.put("credit_reason_code", "amount_error");
            ofANote.put("issued_by", UUID.randomUUID());
            assertRefused(owner, "23514", "corrects an invoice of the institution",
                    () -> insert(owner, "invoicing_fiscal_document", ofANote));
            owner.rollback();
        }
    }

    @Test
    void theNumberOfACreditNoteComesFromARangeOfNotesAndAnInvoiceNeverFromOne() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            takeNumber(owner, institution, s.invoices(), 2);
            Map<String, Object> note = documentColumns(institution, UUID.randomUUID(), s.invoices(), 2, s.invoice().payment(),
                    "50.00", "0.00", "7.50");
            note.put("document_type", "credit_note");
            note.put("original_document_id", s.invoice().id());
            note.put("credit_reason_code", "amount_error");
            assertRefused(owner, "23514", "copies what its CAI range authorized",
                    () -> insert(owner, "invoicing_fiscal_document", note));

            takeNumber(owner, institution, s.notes(), 1);
            Map<String, Object> invoice = documentColumns(institution, UUID.randomUUID(), s.notes(), 1, UUID.randomUUID(),
                    "100.00", "0.00", "15.00");
            invoice.put("document_type", "invoice");
            assertRefused(owner, "23514", "copies what its CAI range authorized",
                    () -> insert(owner, "invoicing_fiscal_document", invoice));

            // The rules of V52 hold for the notes: the counter of the range, no gap.
            Map<String, Object> skipping = with(documentColumns(institution, UUID.randomUUID(), s.notes(), 1,
                    s.invoice().payment(), "50.00", "0.00", "7.50"), "original_document_id", s.invoice().id(),
                    "credit_reason_code", "amount_error", "sequence_number", 2L);
            assertRefused(owner, "23514", "current number of its range",
                    () -> insert(owner, "invoicing_fiscal_document", skipping));
            owner.rollback();
        }
    }

    @Test
    void aCreditNoteIsIssuedAtTheEstablishmentAndEmissionPointOfItsInvoice() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            Range otherPoint = activeRange(owner, institution, "credit_note", 1, 100, s.invoices().establishment(), "009");
            Range otherEstablishment = activeRange(owner, institution, "credit_note", 1, 100, "ZZ9", s.invoices().point());
            for (Range wrong : java.util.List.of(otherPoint, otherEstablishment)) {
                takeNumber(owner, institution, wrong, 1);
                Map<String, Object> note = documentColumns(institution, UUID.randomUUID(), wrong, 1, s.invoice().payment(),
                        "50.00", "0.00", "7.50");
                note.put("original_document_id", s.invoice().id());
                note.put("credit_reason_code", "amount_error");
                assertRefused(owner, "23514", "establishment and emission point of its invoice",
                        () -> insert(owner, "invoicing_fiscal_document", note));
            }
            owner.rollback();
        }
    }

    // --- The lines of a note credit lines of its invoice ---

    @Test
    void theLinesOfACreditNoteCreditLinesOfItsOwnInvoiceRepeatingTheirChargeAndRateAndOnlyANoteHasThem()
            throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            // Another invoice, whose line a note of the first one must not credit.
            Invoice other = invoice(owner, institution, s.invoices(), 2, UUID.randomUUID());
            UUID id = creditNote(owner, institution, s.notes(), 1, s.invoice(), "50.00", "0.00", "7.50");
            FiscalDocumentSql.leaveCredit(owner, institution, id);
            Map<String, Object> line = FiscalDocumentSql.lineColumns(institution, id, 1, s.invoice().chargeId(), "50.00",
                    "0.00", "7.50", "57.50");

            assertRefused(owner, "23514", "names the line it credits",
                    () -> insert(owner, "invoicing_fiscal_document_line", line));
            assertRefused(owner, "23514", "only lines of its own invoice", () -> insert(owner,
                    "invoicing_fiscal_document_line", with(line, "original_line_id", other.lineId(), "charge_id",
                            other.chargeId())));
            assertRefused(owner, "23514", "only lines of its own invoice", () -> insert(owner,
                    "invoicing_fiscal_document_line", with(line, "original_line_id", UUID.randomUUID())));
            assertRefused(owner, "23514", "repeats the charge", () -> insert(owner, "invoicing_fiscal_document_line",
                    with(line, "original_line_id", s.invoice().lineId(), "charge_id", UUID.randomUUID())));
            assertRefused(owner, "23514", "repeats the charge", () -> insert(owner, "invoicing_fiscal_document_line",
                    with(line, "original_line_id", s.invoice().lineId(), "tax_rate_percent", null, "tax_amount",
                            java.math.BigDecimal.ZERO, "unit_price", new java.math.BigDecimal("57.50"))));
            // A line of an invoice credits nothing.
            Map<String, Object> invoiceLine = FiscalDocumentSql.lineColumns(institution, other.id(), 2, UUID.randomUUID(),
                    "1.00", "0.00", "0.00", "1.00");
            assertRefused(owner, "23514", "only a credit note credits lines", () -> insert(owner,
                    "invoicing_fiscal_document_line", with(invoiceLine, "original_line_id", s.invoice().lineId())));

            insert(owner, "invoicing_fiscal_document_line", with(line, "original_line_id", s.invoice().lineId()));
            owner.rollback();
        }
    }

    // --- INV-29 ---

    @Test
    void whatTheNotesCreditOfALineNeverExceedsTheLineAndTheExactRemainderIsAccepted() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            // 60.00 + 9.00 tax, then the remainder 40.00 + 6.00 tax: together exactly the line (100.00 + 15.00).
            note(owner, s, 1, "60.00", "0.00", "9.00");
            markCredited(owner, institution, s.invoice());
            note(owner, s, 2, "40.00", "0.00", "6.00");
            prove(owner);
            assertThat(count(owner, "select count(*) from invoicing_fiscal_document_line where original_line_id is not null"))
                    .isEqualTo(2);

            // A third one of a cent is already too much: 115.01 of 115.00.
            assertRefused(owner, "23514", "never credit more", () -> {
                deferAgain(owner);
                note(owner, s, 3, "0.01", "0.00", "0.00");
                prove(owner);
            });
            owner.rollback();
        }
    }

    @Test
    void aNoteThatCreditsMoreThanTheLineAndTwoNotesOfOneTransactionThatTogetherDoAreRefused() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            // Alone, 115.01 of 115.00.
            assertRefused(owner, "23514", "never credit more", () -> {
                deferAgain(owner);
                note(owner, s, 1, "100.01", "0.00", "15.00");
                markCredited(owner, institution, s.invoice());
                prove(owner);
            });
            // Two notes of 69.00, each below the line, are 138.00 together.
            assertRefused(owner, "23514", "never credit more", () -> {
                deferAgain(owner);
                note(owner, s, 1, "60.00", "0.00", "9.00");
                note(owner, s, 2, "60.00", "0.00", "9.00");
                markCredited(owner, institution, s.invoice());
                prove(owner);
            });
            owner.rollback();
        }
    }

    @Test
    void theTaxTheDiscountAndTheBaseOfALineAreCappedToo() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            // Within the total (115.00) but with more tax than the line has (25.00 of 15.00).
            assertRefused(owner, "23514", "never credit more", () -> {
                deferAgain(owner);
                note(owner, s, 1, "90.00", "0.00", "25.00");
                markCredited(owner, institution, s.invoice());
                prove(owner);
            });
            // With a discount the line never had.
            assertRefused(owner, "23514", "never credit more", () -> {
                deferAgain(owner);
                note(owner, s, 1, "100.00", "1.00", "15.00");
                markCredited(owner, institution, s.invoice());
                prove(owner);
            });
            // With more base than the line has (110.00 of 100.00) and less tax, for a total within the line.
            assertRefused(owner, "23514", "never credit more", () -> {
                deferAgain(owner);
                note(owner, s, 1, "110.00", "0.00", "5.00");
                markCredited(owner, institution, s.invoice());
                prove(owner);
            });
            owner.rollback();
        }
    }

    @Test
    void theLimitHoldsAcrossTransactionsToo() throws SQLException {
        UUID institution = UUID.randomUUID();
        Setup s;
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            s = setup(owner, institution);
            note(owner, s, 1, "60.00", "0.00", "9.00");
            markCredited(owner, institution, s.invoice());
            owner.commit();
        }
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            note(owner, s, 2, "60.00", "0.00", "9.00");
            assertThatThrownBy(owner::commit).isInstanceOfSatisfying(SQLException.class, e -> {
                assertThat(e.getSQLState()).isEqualTo("23514");
                assertThat(e.getMessage()).contains("never credit more");
            });
        }
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            assertThat(count(owner, "select count(*) from invoicing_fiscal_document where document_type = 'credit_note'"))
                    .as("only the first note").isEqualTo(1);
            owner.rollback();
        }
    }

    @Test
    void twoNotesOfTheSameLineThatRaceTakeTurnsAndTheSecondOneIsRefused() throws Exception {
        UUID institution = UUID.randomUUID();
        Setup s;
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            s = setup(owner, institution);
            // A first note already credited the invoice, so the two that race do not touch its status. Notes of one invoice
            // share its establishment and emission point, so they share the range: the second waits for the first one's lock
            // (the counter of the range and the invoice are both held until it commits).
            note(owner, s, 1, "10.00", "0.00", "1.50");
            markCredited(owner, institution, s.invoice());
            owner.commit();
        }
        AtomicReference<SQLException> failure = new AtomicReference<>();
        try (Connection first = SharedPostgresContainer.connectionAs("confia_admin_app");
                Connection second = SharedPostgresContainer.connectionAs("confia_admin_app")) {
            first.setAutoCommit(false);
            second.setAutoCommit(false);
            StaffRoleFixtures.fixInstitution(first, institution);
            StaffRoleFixtures.fixInstitution(second, institution);
            // The first one credits 69.00 of the 103.50 that are left, and has not committed.
            note(first, s, 2, "60.00", "0.00", "9.00");

            // The second one credits 69.00 too: it waits for the first one.
            CompletableFuture<Void> racing = CompletableFuture.runAsync(() -> {
                try {
                    UUID id = creditNote(second, institution, s.notes(), 3, s.invoice(), "60.00", "0.00", "9.00");
                    noteLine(second, institution, id, 1, s.invoice(), "60.00", "0.00", "9.00", "69.00");
                    FiscalDocumentSql.leaveCredit(second, institution, id);
                    second.commit();
                } catch (SQLException e) {
                    failure.set(e);
                }
            });
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (!waitingForALock(first) && System.nanoTime() < deadline) {
                Thread.sleep(50);
            }
            assertThat(waitingForALock(first)).as("the second note waits for the first one").isTrue();
            first.commit();
            racing.get(10, TimeUnit.SECONDS);

            assertThat(failure.get() != null).as("the second note failed").isTrue();
            assertThat(failure.get().getSQLState()).isEqualTo("23514");
            assertThat(failure.get().getMessage()).contains("never credit more");
            second.rollback();
        }
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            assertThat(count(owner, "select count(*) from invoicing_fiscal_document where document_type = 'credit_note'"))
                    .as("the first note and the one before it").isEqualTo(2);
            owner.rollback();
        }
    }

    private static boolean waitingForALock(Connection observer) throws SQLException {
        return count(observer, "select count(*) from pg_stat_activity where wait_event_type = 'Lock' "
                + "and datname = current_database() and pid <> pg_backend_pid()") > 0;
    }

    @Test
    void underRepeatableReadTheCheckCannotSeeTheOtherNotesAndRefusesInsteadOfGuessing() throws SQLException {
        UUID institution = UUID.randomUUID();
        Setup s;
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            s = setup(owner, institution);
            owner.commit();
        }
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            owner.rollback();
            owner.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            StaffRoleFixtures.fixInstitution(owner, institution);
            note(owner, s, 1, "50.00", "0.00", "7.50");
            markCredited(owner, institution, s.invoice());
            assertRefused(owner, "23514", "READ COMMITTED or SERIALIZABLE", () -> prove(owner));
            owner.rollback();
        }
    }

    // --- The status of the invoice ---

    @Test
    void theInvoiceBecomesCreditedOnlyWithANoteOfItAndOnlyForwardAndAnInvoiceWithANoteIsCreditedAtCommit()
            throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            String id = s.invoice().id().toString();
            // Not by itself, and not to voided without the approval of a void request (V56).
            assertRefused(owner, "23001", "together with a credit note",
                    () -> update(owner, "update invoicing_fiscal_document set status = 'credited' where id = ?", s.invoice().id()));
            assertRefused(owner, "23001", "together with the approval",
                    () -> update(owner, "update invoicing_fiscal_document set status = 'voided' where id = ?", s.invoice().id()));

            note(owner, s, 1, "50.00", "0.00", "7.50");
            // A note whose invoice is still issued does not commit.
            assertRefused(owner, "23514", "an invoice with a credit note is credited", () -> {
                deferAgain(owner);
                prove(owner);
            });
            deferAgain(owner);
            markCredited(owner, institution, s.invoice());
            prove(owner);
            // Credited stays credited (an update that moves nothing), never back, never to voided.
            markCredited(owner, institution, s.invoice());
            assertRefused(owner, "23001", "not allowed",
                    () -> update(owner, "update invoicing_fiscal_document set status = 'issued' where id = ?", s.invoice().id()));
            assertRefused(owner, "23001", "not allowed",
                    () -> update(owner, "update invoicing_fiscal_document set status = 'voided' where id = ?", s.invoice().id()));
            // A note is never credited: only an invoice is.
            UUID noteId = UUID.fromString(textOf(owner, "select id::text from invoicing_fiscal_document where document_type = "
                    + "'credit_note'"));
            assertRefused(owner, "23001", "together with a credit note", () -> update(owner,
                    "update invoicing_fiscal_document set status = 'credited' where id = ?", noteId));
            assertThat(textOf(owner, "select status from invoicing_fiscal_document where id = '" + id + "'"))
                    .isEqualTo("credited");
            owner.rollback();
        }
    }

    @Test
    void aCreditNoteIsInsertOnlyLikeTheInvoice() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Setup s = setup(owner, institution);
            UUID note = note(owner, s, 1, "50.00", "0.00", "7.50");
            markCredited(owner, institution, s.invoice());
            prove(owner);

            for (String change : java.util.List.of("original_document_id = null", "credit_reason_code = 'other'",
                    "credit_reason_text = 'x'", "grand_total = 58.00", "content_hash = repeat('c', 64)")) {
                assertRefused(owner, "23001", "never changes", () -> update(owner,
                        "update invoicing_fiscal_document set " + change + " where id = ?", note));
            }
            assertRefused(owner, "23001", "never deleted",
                    () -> update(owner, "delete from invoicing_fiscal_document where id = ?", note));
            assertRefused(owner, "23001", "never changes", () -> update(owner,
                    "update invoicing_fiscal_document_line set original_line_id = null where document_id = ?", note));
            assertRefused(owner, "23001", "never changes",
                    () -> update(owner, "delete from invoicing_fiscal_document_line where document_id = ?", note));
            // The invoice it credits keeps all its content: only the status moved.
            assertRefused(owner, "23001", "never changes", () -> update(owner,
                    "update invoicing_fiscal_document set grand_total = 1.00 where id = ?", s.invoice().id()));
            owner.rollback();
        }
    }

    // --- Privileges and row-level security ---

    @Test
    void theApplicationRoleIssuesTheNoteAndMovesTheInvoiceToCreditedAndChangesNothingElse() throws SQLException {
        UUID institution = UUID.randomUUID();
        Setup s;
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            s = setup(owner, institution);
            owner.commit();
        }
        try (Connection admin = SharedPostgresContainer.connectionAs("confia_admin_app")) {
            admin.setAutoCommit(false);
            StaffRoleFixtures.fixInstitution(admin, institution);
            // The issuance: the note of the invoice, its line, and the invoice moves to credited.
            note(admin, s, 1, "50.00", "0.00", "7.50");
            markCredited(admin, institution, s.invoice());
            prove(admin);
            assertThat(textOf(admin, "select status from invoicing_fiscal_document where id = '" + s.invoice().id() + "'"))
                    .isEqualTo("credited");

            for (String sql : java.util.List.of("update invoicing_fiscal_document set receiver_name = 'x'",
                    "update invoicing_fiscal_document set original_document_id = null",
                    "update invoicing_fiscal_document set credit_reason_code = 'other'",
                    "update invoicing_fiscal_document set grand_total = 1.00",
                    "update invoicing_fiscal_document_line set original_line_id = null", "delete from invoicing_fiscal_document",
                    "delete from invoicing_fiscal_document_line")) {
                SQLException e = rejected(admin, () -> admin.createStatement().execute(sql));
                assertThat(e.getSQLState()).as(sql).isEqualTo("42501");
            }
            // The value of the status is guarded by the trigger, not by the grant: voided without an approved void request is
            // refused to the application too.
            assertRefused(admin, "23001", "together with the approval", () -> admin.createStatement()
                    .execute("update invoicing_fiscal_document set status = 'voided'"));
            admin.rollback();
        }
    }

    @Test
    void anInstitutionNeverReadsNorCreditsTheInvoicesOfAnother() throws SQLException {
        UUID mine = UUID.randomUUID();
        UUID theirs = UUID.randomUUID();
        Setup s;
        try (Connection owner = StaffRoleFixtures.ownerTransaction(mine)) {
            s = setup(owner, mine);
            note(owner, s, 1, "50.00", "0.00", "7.50");
            markCredited(owner, mine, s.invoice());
            owner.commit();
        }
        Range theirNotes;
        try (Connection owner = StaffRoleFixtures.ownerTransaction(theirs)) {
            theirNotes = activeRange(owner, theirs, "credit_note", 1, 100);
            owner.commit();
        }
        try (Connection admin = SharedPostgresContainer.connectionAs("confia_admin_app")) {
            admin.setAutoCommit(false);
            StaffRoleFixtures.fixInstitution(admin, theirs);
            assertThat(count(admin, "select count(*) from invoicing_fiscal_document where original_document_id is not null"))
                    .isZero();
            // Their institution holds a range of notes of its own and tries to credit my invoice: the invoice is not theirs.
            takeNumber(admin, theirs, theirNotes, 1);
            Map<String, Object> forged = documentColumns(theirs, UUID.randomUUID(), theirNotes, 1, s.invoice().payment(),
                    "10.00", "0.00", "1.50");
            forged.put("original_document_id", s.invoice().id());
            forged.put("credit_reason_code", "amount_error");
            assertRefused(admin, "23514", "corrects an invoice of the institution",
                    () -> insert(admin, "invoicing_fiscal_document", forged));
            admin.rollback();
        }
    }
}
