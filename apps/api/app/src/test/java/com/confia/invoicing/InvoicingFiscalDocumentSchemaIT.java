package com.confia.invoicing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.support.CommittingPostgresIntegrationTest;
import com.confia.support.SharedPostgresContainer;
import com.confia.support.StaffRoleFixtures;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;

/**
 * The tables of the fiscal documents (V52) against a real PostgreSQL (docs/cortes/invoicing-invoice-issuance.md): the checks,
 * INV-25 (insert-only), INV-26 (one number per range, no gap), INV-27 (an active range, its numbers, its deadline day in
 * Honduras), INV-30 (the totals are the sums of the lines, proven by the deferred trigger), one invoice per payment, the
 * row-level security, the privileges and the grant on the counter of the CAI ranges. Rejections run as {@code confia_owner},
 * which holds every privilege, so what refuses the row is the constraint or the trigger under test; the grants have their own
 * tests as {@code confia_admin_app}. The CAI, the codes and the RTNs are inputs of the cases, not real fiscal values.
 */
class InvoicingFiscalDocumentSchemaIT extends CommittingPostgresIntegrationTest {

    private static final UUID REGISTRANT = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID APPROVER = UUID.fromString("00000000-0000-0000-0000-0000000000b2");
    private static final UUID ISSUER_USER = UUID.fromString("00000000-0000-0000-0000-00000000e001");
    private static final String ENCRYPTED_RTN = "v1:dek-1:AAAA:BBBB:CCCC";
    private static final String HASH = "b".repeat(64);
    private static final String REQUEST_HASH = "a".repeat(64);
    private static final LocalDate DEADLINE = LocalDate.of(2099, 12, 31);
    private static final AtomicInteger COMBINATIONS = new AtomicInteger();

    private interface SqlAction {
        void run() throws SQLException;
    }

    private record Range(UUID id, String establishment, long from, long to) {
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

    /** {@link #rejected} that says which case was accepted when one was. */
    private static SQLException refusedWith(Connection connection, Object[] overrides, SqlAction statement)
            throws SQLException {
        try {
            return rejected(connection, statement);
        } catch (AssertionError accepted) {
            throw new AssertionError("accepted: " + Arrays.toString(overrides), accepted);
        }
    }

    private static void assertRefused(Connection c, String sqlState, String text, SqlAction statement) throws SQLException {
        SQLException e = rejected(c, statement);
        assertThat(e.getSQLState()).isEqualTo(sqlState);
        assertThat(e.getMessage()).contains(text);
    }

    private static void update(Connection c, String sql, Object... parameters) throws SQLException {
        try (PreparedStatement s = c.prepareStatement(sql)) {
            for (int i = 0; i < parameters.length; i++) {
                s.setObject(i + 1, parameters[i]);
            }
            s.executeUpdate();
        }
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

    private static BigDecimal n(String amount) {
        return new BigDecimal(amount);
    }

    private static Range activeRange(Connection c, UUID institution, long from, long to) throws SQLException {
        return activeRange(c, institution, from, to, LocalDate.of(2026, 11, 30), DEADLINE);
    }

    /** A range of invoices, its own combination, activated by the approver and unused. */
    private static Range activeRange(Connection c, UUID institution, long from, long to, LocalDate authorizedOn,
            LocalDate deadline) throws SQLException {
        UUID id = UUID.randomUUID();
        String establishment = "E" + COMBINATIONS.incrementAndGet();
        update(c, """
                insert into invoicing_cai_range (institution_id, id, cai, document_type, establishment_code,
                    emission_point_code, range_from, range_to, current_number, authorized_on, issuance_deadline, registered_by)
                values (?, ?, 'ABC-123', 'invoice', ?, '001', ?, ?, ? - 1, ?, ?, ?)
                """, institution, id, establishment, from, to, from, authorizedOn, deadline, REGISTRANT);
        update(c, """
                update invoicing_cai_range set status = 'active', activated_by = ?, activated_at = clock_timestamp()
                 where institution_id = ? and id = ?
                """, APPROVER, institution, id);
        return new Range(id, establishment, from, to);
    }

    /** The counter of the range moves first, as the issuance does. */
    private static void takeNumber(Connection c, UUID institution, Range range, long number) throws SQLException {
        update(c, "update invoicing_cai_range set current_number = ? where institution_id = ? and id = ?", number,
                institution, range.id());
    }

    private static void insert(Connection c, String table, Map<String, Object> columns) throws SQLException {
        String names = String.join(", ", columns.keySet());
        String marks = String.join(", ", columns.keySet().stream().map(k -> "?").toList());
        update(c, "insert into " + table + " (" + names + ") values (" + marks + ")", columns.values().toArray());
    }

    private static Map<String, Object> documentColumns(UUID institution, UUID id, Range range, long sequence, UUID payment) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("institution_id", institution);
        d.put("id", id);
        d.put("document_type", "invoice");
        d.put("cai_range_id", range.id());
        d.put("establishment_code", range.establishment());
        d.put("emission_point_code", "001");
        d.put("type_code", "01");
        d.put("sequence_number", sequence);
        d.put("cai", "ABC-123");
        d.put("authorized_from", range.from());
        d.put("authorized_to", range.to());
        d.put("issuance_deadline", DEADLINE);
        d.put("issued_at", OffsetDateTime.now());
        d.put("issuer_name", "Colegio Ejemplo");
        d.put("issuer_rtn", "08011999123456");
        d.put("issuer_address", "Col. Centro");
        d.put("receiver_name", "Maria Perez");
        d.put("receiver_rtn_encrypted", ENCRYPTED_RTN);
        d.put("subtotal", n("100.00"));
        d.put("discount_total", n("0.00"));
        d.put("tax_total", n("15.00"));
        d.put("grand_total", n("115.00"));
        d.put("currency", "HNL");
        d.put("status", "issued");
        d.put("payment_id", payment);
        d.put("content_hash", HASH);
        d.put("issued_by", ISSUER_USER);
        d.put("request_key", "key-" + UUID.randomUUID());
        d.put("request_hash", REQUEST_HASH);
        return d;
    }

    private static Map<String, Object> lineColumns(UUID institution, UUID document, int number) {
        Map<String, Object> l = new LinkedHashMap<>();
        l.put("institution_id", institution);
        l.put("id", UUID.randomUUID());
        l.put("document_id", document);
        l.put("line_number", number);
        l.put("charge_id", UUID.randomUUID());
        l.put("description", "Tuition 2026-03");
        l.put("quantity", 1);
        l.put("unit_price", n("100.00"));
        l.put("discount_amount", n("0.00"));
        l.put("tax_rate_percent", n("15.0000"));
        l.put("tax_amount", n("15.00"));
        l.put("line_total", n("115.00"));
        l.put("currency", "HNL");
        return l;
    }

    private static void insertDocument(Connection c, Map<String, Object> columns) throws SQLException {
        insert(c, "invoicing_fiscal_document", columns);
    }

    private static void insertLine(Connection c, Map<String, Object> columns) throws SQLException {
        insert(c, "invoicing_fiscal_document_line", columns);
    }

    /** An invoice of 115.00 with its one line, number {@code sequence}, the counter moved to it first. */
    private static UUID issue(Connection c, UUID institution, Range range, long sequence) throws SQLException {
        takeNumber(c, institution, range, sequence);
        UUID id = UUID.randomUUID();
        insertDocument(c, documentColumns(institution, id, range, sequence, UUID.randomUUID()));
        insertLine(c, lineColumns(institution, id, 1));
        return id;
    }

    /** Runs the deferred checks now (and the following inserts are checked at once). */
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

    private static String constraintOf(SQLException e) {
        return ((PSQLException) e).getServerErrorMessage().getConstraint();
    }

    // --- The invoice that is right ---

    @Test
    void aDocumentWithItsLinesAndTheCounterOfItsRangeIsAcceptedAndItsReceiverMayHaveNoRtn() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Range range = activeRange(owner, institution, 1, 1000);
            issue(owner, institution, range, 1);
            takeNumber(owner, institution, range, 2);
            UUID second = UUID.randomUUID();
            insertDocument(owner, with(documentColumns(institution, second, range, 2, UUID.randomUUID()),
                    "receiver_rtn_encrypted", null));
            insertLine(owner, lineColumns(institution, second, 1));
            prove(owner);

            assertThat(count(owner, "select count(*) from invoicing_fiscal_document")).isEqualTo(2);
            assertThat(count(owner, "select count(*) from invoicing_fiscal_document_line")).isEqualTo(2);
            owner.rollback();
        }
    }

    @Test
    void theDeferredTotalsCheckRunsAtCommitSoACommittedDocumentIsWholeAndAnIncompleteOneNeverCommits() throws SQLException {
        UUID institution = UUID.randomUUID();
        Range range;
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            range = activeRange(owner, institution, 1, 1000);
            issue(owner, institution, range, 1);
            owner.commit();
        }
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            assertThat(count(owner, "select count(*) from invoicing_fiscal_document")).isEqualTo(1);
            takeNumber(owner, institution, range, 2);
            insertDocument(owner, documentColumns(institution, UUID.randomUUID(), range, 2, UUID.randomUUID()));

            assertThatThrownBy(owner::commit).isInstanceOfSatisfying(SQLException.class, e -> {
                assertThat(e.getSQLState()).isEqualTo("23514");
                assertThat(e.getMessage()).contains("sums of its lines");
            });
        }
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            assertThat(count(owner, "select count(*) from invoicing_fiscal_document")).as("nothing of the failed one").isEqualTo(1);
            assertThat(count(owner, "select current_number from invoicing_cai_range")).isEqualTo(1);
            owner.rollback();
        }
    }

    // --- INV-30 ---

    @Test
    void theTotalsAreTheSumsOfTheLinesAndADocumentWithoutLinesOrWithAnotherTotalIsRefused() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Range range = activeRange(owner, institution, 1, 1000);
            takeNumber(owner, institution, range, 1);

            assertRefused(owner, "23514", "sums of its lines", () -> {
                deferAgain(owner);
                insertDocument(owner, documentColumns(institution, UUID.randomUUID(), range, 1, UUID.randomUUID()));
                prove(owner);
            });

            // A document of 200 / 30 / 230 with a line of 100 / 15 / 115.
            assertRefused(owner, "23514", "sums of its lines", () -> {
                deferAgain(owner);
                UUID id = UUID.randomUUID();
                insertDocument(owner, with(documentColumns(institution, id, range, 1, UUID.randomUUID()),
                        "subtotal", n("200.00"), "tax_total", n("30.00"), "grand_total", n("230.00")));
                insertLine(owner, lineColumns(institution, id, 1));
                prove(owner);
            });

            // The tax alone differs: 100 / 14 / 114 against a line of 100 / 15 / 115.
            assertRefused(owner, "23514", "sums of its lines", () -> {
                deferAgain(owner);
                UUID id = UUID.randomUUID();
                insertDocument(owner, with(documentColumns(institution, id, range, 1, UUID.randomUUID()),
                        "tax_total", n("14.00"), "grand_total", n("114.00")));
                insertLine(owner, lineColumns(institution, id, 1));
                prove(owner);
            });

            // Two lines of 100 / 15 / 115 and 200 less 20 plus 27 / 207 add up to 300 / 20 / 42 / 322.
            deferAgain(owner);
            UUID id = UUID.randomUUID();
            insertDocument(owner, with(documentColumns(institution, id, range, 1, UUID.randomUUID()),
                    "subtotal", n("300.00"), "discount_total", n("20.00"), "tax_total", n("42.00"),
                    "grand_total", n("322.00")));
            insertLine(owner, lineColumns(institution, id, 1));
            insertLine(owner, with(lineColumns(institution, id, 2), "unit_price", n("200.00"),
                    "discount_amount", n("20.00"), "tax_amount", n("27.00"), "line_total", n("207.00")));
            prove(owner);

            // A line added after the proof breaks it: every line is above zero.
            assertRefused(owner, "23514", "sums of its lines", () -> insertLine(owner, lineColumns(institution, id, 3)));
            owner.rollback();
        }
    }

    // --- Checks of a document ---

    @Test
    void theColumnsOfADocumentAreChecked() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Range range = activeRange(owner, institution, 1, 1000);
            takeNumber(owner, institution, range, 1);
            Map<String, Object> base = documentColumns(institution, UUID.randomUUID(), range, 1, UUID.randomUUID());
            Object[][] cases = {
                    {"invoicing_fiscal_document_amounts_chk", new Object[] {"subtotal", n("100.001"), "grand_total", n("115.001")}},
                    {"invoicing_fiscal_document_amounts_chk",
                            new Object[] {"subtotal", n("0.00"), "tax_total", n("0.00"), "grand_total", n("0.00")}},
                    {"invoicing_fiscal_document_amounts_chk", new Object[] {"discount_total", n("-1.00"), "grand_total", n("114.00")}},
                    {"invoicing_fiscal_document_balance_chk", new Object[] {"grand_total", n("116.00")}},
                    {"invoicing_fiscal_document_currency_chk", new Object[] {"currency", "EUR"}},
                    {"invoicing_fiscal_document_hash_chk", new Object[] {"content_hash", "B".repeat(64)}},
                    {"invoicing_fiscal_document_hash_chk", new Object[] {"content_hash", "b".repeat(63)}},
                    {"invoicing_fiscal_document_request_hash_chk", new Object[] {"request_hash", "z".repeat(64)}},
                    {"invoicing_fiscal_document_key_chk", new Object[] {"request_key", "has space"}},
                    {"invoicing_fiscal_document_issuer_chk", new Object[] {"issuer_rtn", "08-01"}},
                    {"invoicing_fiscal_document_issuer_chk", new Object[] {"issuer_name", "  "}},
                    {"invoicing_fiscal_document_receiver_chk", new Object[] {"receiver_name", ""}},
                    {"invoicing_fiscal_document_receiver_chk", new Object[] {"receiver_rtn_encrypted", "08011980123456"}},
                    {"invoicing_fiscal_document_receiver_chk", new Object[] {"receiver_rtn_encrypted", "v1:dek::BBBB:CCCC"}},
                    {"invoicing_fiscal_document_codes_chk", new Object[] {"type_code", "1A"}},
            };
            for (Object[] testCase : cases) {
                Object[] overrides = (Object[]) testCase[1];
                Map<String, Object> row = with(base, overrides);
                SQLException e = refusedWith(owner, overrides, () -> insertDocument(owner, row));
                assertThat(e.getSQLState()).as(testCase[0] + " " + Arrays.toString(overrides)).isEqualTo("23514");
                assertThat(constraintOf(e)).as(Arrays.toString(overrides)).isEqualTo(testCase[0]);
            }
            owner.rollback();
        }
    }

    // --- Checks of a line ---

    @Test
    void theColumnsOfALineAreChecked() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Range range = activeRange(owner, institution, 1, 1000);
            takeNumber(owner, institution, range, 1);
            UUID document = UUID.randomUUID();
            insertDocument(owner, documentColumns(institution, document, range, 1, UUID.randomUUID()));
            Map<String, Object> base = lineColumns(institution, document, 1);
            Object[][] cases = {
                    {"invoicing_fiscal_document_line_identity_chk", "23514", new Object[] {"line_total", n("116.00")}},
                    {"invoicing_fiscal_document_line_identity_chk", "23514", new Object[] {"quantity", 2}},
                    {"invoicing_fiscal_document_line_rate_chk", "23514", new Object[] {"tax_rate_percent", null}},
                    {"invoicing_fiscal_document_line_rate_chk", "23514", new Object[] {"tax_rate_percent", n("0.0000")}},
                    {"invoicing_fiscal_document_line_rate_chk", "23514", new Object[] {"tax_rate_percent", n("100.0001")}},
                    {"invoicing_fiscal_document_line_amounts_chk", "23514",
                            new Object[] {"unit_price", n("100.005"), "line_total", n("115.005")}},
                    {"invoicing_fiscal_document_line_amounts_chk", "23514",
                            new Object[] {"unit_price", n("0.00"), "line_total", n("15.00")}},
                    {"invoicing_fiscal_document_line_amounts_chk", "23514",
                            new Object[] {"discount_amount", n("-1.00"), "line_total", n("114.00")}},
                    {"invoicing_fiscal_document_line_shape_chk", "23514", new Object[] {"quantity", 0, "line_total", n("15.00")}},
                    {"invoicing_fiscal_document_line_shape_chk", "23514", new Object[] {"line_number", 0}},
                    {"invoicing_fiscal_document_line_shape_chk", "23514", new Object[] {"description", " "}},
                    // A line is in the currency of its document.
                    {"invoicing_fiscal_document_line_document_fk", "23503", new Object[] {"currency", "USD"}},
            };
            for (Object[] testCase : cases) {
                Object[] overrides = (Object[]) testCase[2];
                Map<String, Object> row = with(base, overrides);
                SQLException e = refusedWith(owner, overrides, () -> insertLine(owner, row));
                assertThat(e.getSQLState()).as(testCase[0] + " " + Arrays.toString(overrides)).isEqualTo(testCase[1]);
                assertThat(constraintOf(e)).as(Arrays.toString(overrides)).isEqualTo(testCase[0]);
            }
            // An exempt line has a null rate and no tax.
            insertLine(owner, with(base, "tax_rate_percent", null, "tax_amount", n("0.00"), "line_total", n("100.00")));
            // The same charge, and the same position, twice in one document.
            Map<String, Object> sameCharge = with(lineColumns(institution, document, 2), "charge_id", base.get("charge_id"));
            assertThat(constraintOf(rejected(owner, () -> insertLine(owner, sameCharge))))
                    .isEqualTo("invoicing_fiscal_document_line_charge_uq");
            assertThat(constraintOf(rejected(owner, () -> insertLine(owner, lineColumns(institution, document, 1)))))
                    .isEqualTo("invoicing_fiscal_document_line_position_uq");
            owner.rollback();
        }
    }

    // --- INV-26 and INV-27 ---

    @Test
    void aDocumentCopiesWhatItsRangeAuthorizedAndTakesTheNumberTheCounterReached() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Range range = activeRange(owner, institution, 1, 1000);
            takeNumber(owner, institution, range, 1);
            Map<String, Object> base = documentColumns(institution, UUID.randomUUID(), range, 1, UUID.randomUUID());

            for (Object[] change : new Object[][] {{"cai", "OTHER-1"}, {"document_type", "receipt"},
                    {"establishment_code", "ZZZ"}, {"emission_point_code", "009"}, {"authorized_from", 2L},
                    {"authorized_to", 999L}, {"issuance_deadline", LocalDate.of(2099, 12, 30)}}) {
                assertRefused(owner, "23514", "copies what its CAI range authorized",
                        () -> insertDocument(owner, with(base, change[0], change[1])));
            }
            assertRefused(owner, "23514", "born issued", () -> insertDocument(owner, with(base, "status", "voided")));
            // The counter has not reached 2.
            assertRefused(owner, "23514", "current number of its range",
                    () -> insertDocument(owner, with(base, "sequence_number", 2L)));
            owner.rollback();
        }
    }

    @Test
    void aCounterThatMovedWithoutADocumentNeverLeavesAGapAndANumberIsNeverIssuedTwice() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Range gap = activeRange(owner, institution, 1, 1000);
            takeNumber(owner, institution, gap, 2);
            assertRefused(owner, "23514", "without gaps", () -> insertDocument(owner,
                    documentColumns(institution, UUID.randomUUID(), gap, 2, UUID.randomUUID())));

            Range twice = activeRange(owner, institution, 1, 1000);
            issue(owner, institution, twice, 1);
            assertRefused(owner, "23514", "without gaps", () -> insertDocument(owner,
                    documentColumns(institution, UUID.randomUUID(), twice, 1, UUID.randomUUID())));
            owner.rollback();
        }
    }

    @Test
    void theUniqueIndexOfTheNumberHoldsEvenWithTheGuardOutOfTheWay() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Range range = activeRange(owner, institution, 1, 1000);
            issue(owner, institution, range, 1);
            // The pending deferred checks run first (a table with pending trigger events cannot be altered); DDL is
            // transactional, so the guard is back when this transaction is rolled back.
            prove(owner);
            update(owner, "alter table invoicing_fiscal_document disable trigger invoicing_fiscal_document_guard_trg");
            SQLException e = rejected(owner, () -> insertDocument(owner,
                    documentColumns(institution, UUID.randomUUID(), range, 1, UUID.randomUUID())));
            assertThat(e.getSQLState()).isEqualTo("23505");
            assertThat(constraintOf(e)).isEqualTo("invoicing_fiscal_document_number_uq");
            owner.rollback();
        }
    }

    @Test
    void onlyAnActiveRangeOrAnExhaustedOneIssuesAndAnExhaustedRangeIssuesItsLastNumber() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Range pending = new Range(UUID.randomUUID(), "P1", 1, 1000);
            update(owner, """
                    insert into invoicing_cai_range (institution_id, id, cai, document_type, establishment_code,
                        emission_point_code, range_from, range_to, current_number, authorized_on, issuance_deadline,
                        registered_by)
                    values (?, ?, 'ABC-123', 'invoice', ?, '001', 1, 1000, 0, date '2026-11-30', ?, ?)
                    """, institution, pending.id(), pending.establishment(), DEADLINE, REGISTRANT);
            takeNumber(owner, institution, pending, 1);
            assertRefused(owner, "23514", "active range", () -> insertDocument(owner,
                    documentColumns(institution, UUID.randomUUID(), pending, 1, UUID.randomUUID())));

            Range suspended = activeRange(owner, institution, 1, 1000);
            takeNumber(owner, institution, suspended, 1);
            update(owner, """
                    update invoicing_cai_range set status = 'suspended', suspended_by = ?, suspended_at = clock_timestamp(),
                        suspension_reason = 'withdrawn' where id = ?
                    """, APPROVER, suspended.id());
            assertRefused(owner, "23514", "active range", () -> insertDocument(owner,
                    documentColumns(institution, UUID.randomUUID(), suspended, 1, UUID.randomUUID())));

            Range expired = activeRange(owner, institution, 1, 1000);
            takeNumber(owner, institution, expired, 1);
            update(owner, "update invoicing_cai_range set status = 'expired' where id = ?", expired.id());
            assertRefused(owner, "23514", "active range", () -> insertDocument(owner,
                    documentColumns(institution, UUID.randomUUID(), expired, 1, UUID.randomUUID())));

            // The last number, taken together with the move to exhausted.
            Range single = activeRange(owner, institution, 7, 7);
            update(owner, "update invoicing_cai_range set status = 'exhausted', current_number = 7 where id = ?", single.id());
            insertDocument(owner, documentColumns(institution, UUID.randomUUID(), single, 7, UUID.randomUUID()));
            assertThat(count(owner, "select count(*) from invoicing_fiscal_document")).isEqualTo(1);
            owner.rollback();
        }
    }

    @Test
    void anExhaustedRangeIssuesOnlyItsLastNumberWhateverTheApplicationDidToItsStatus() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Range range = activeRange(owner, institution, 1, 1000);
            issue(owner, institution, range, 1);
            // V51 lets the status move to exhausted at any counter; the document guard does not take it as proof.
            update(owner, "update invoicing_cai_range set status = 'exhausted' where id = ?", range.id());
            takeNumber(owner, institution, range, 2);
            assertRefused(owner, "23514", "only its last number", () -> insertDocument(owner,
                    documentColumns(institution, UUID.randomUUID(), range, 2, UUID.randomUUID())));
            owner.rollback();
        }
    }

    @Test
    void aBackDatedIssuedAtCannotCarryADocumentPastAnExpiredDeadline() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            // The deadline passed in 2020; the document claims to be issued inside the authorized window.
            Range range = activeRange(owner, institution, 1, 1000, LocalDate.of(2020, 1, 1), LocalDate.of(2020, 12, 31));
            takeNumber(owner, institution, range, 1);
            Map<String, Object> base = with(documentColumns(institution, UUID.randomUUID(), range, 1, UUID.randomUUID()),
                    "issuance_deadline", LocalDate.of(2020, 12, 31));
            assertRefused(owner, "23514", "by the deadline", () -> insertDocument(owner,
                    with(base, "issued_at", OffsetDateTime.parse("2020-06-01T12:00:00-06:00"))));
            assertRefused(owner, "23514", "by the deadline", () -> insertDocument(owner, base));
            owner.rollback();
        }
    }

    @Test
    void theDeadlineIsTheDayInHondurasAndTheDeadlineDayItselfIsValid() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Range range = activeRange(owner, institution, 1, 1000);
            takeNumber(owner, institution, range, 1);
            Map<String, Object> base = documentColumns(institution, UUID.randomUUID(), range, 1, UUID.randomUUID());

            // 2100-01-01 00:00 in Honduras is the next day; 2100-01-01 05:59:59 UTC is still 2099-12-31 there.
            assertRefused(owner, "23514", "by the deadline", () -> insertDocument(owner,
                    with(base, "issued_at", OffsetDateTime.parse("2100-01-01T00:00:00-06:00"))));
            assertRefused(owner, "23514", "by the deadline", () -> insertDocument(owner,
                    with(base, "issued_at", OffsetDateTime.parse("2100-01-01T06:00:00Z"))));
            insertDocument(owner, with(base, "issued_at", OffsetDateTime.parse("2100-01-01T05:59:59.999999Z")));
            assertThat(count(owner, "select count(*) from invoicing_fiscal_document")).isEqualTo(1);
            owner.rollback();
        }
    }

    @Test
    void oneInvoicePerPaymentAndOneRequestKeyPerDocument() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Range range = activeRange(owner, institution, 1, 1000);
            UUID payment = UUID.randomUUID();
            takeNumber(owner, institution, range, 1);
            Map<String, Object> first = documentColumns(institution, UUID.randomUUID(), range, 1, payment);
            insertDocument(owner, first);
            takeNumber(owner, institution, range, 2);

            SQLException samePayment = rejected(owner, () -> insertDocument(owner,
                    documentColumns(institution, UUID.randomUUID(), range, 2, payment)));
            assertThat(samePayment.getSQLState()).isEqualTo("23505");
            assertThat(constraintOf(samePayment)).isEqualTo("invoicing_fiscal_document_payment_uq");

            SQLException sameKey = rejected(owner, () -> insertDocument(owner,
                    with(documentColumns(institution, UUID.randomUUID(), range, 2, UUID.randomUUID()),
                            "request_key", first.get("request_key"))));
            assertThat(sameKey.getSQLState()).isEqualTo("23505");
            assertThat(constraintOf(sameKey)).isEqualTo("invoicing_fiscal_document_key_uq");

            insertDocument(owner, documentColumns(institution, UUID.randomUUID(), range, 2, UUID.randomUUID()));
            owner.rollback();
        }
    }

    // --- INV-25 ---

    @Test
    void anIssuedDocumentAndItsLinesNeverChangeAndNothingIsDeletedEvenForTheSchemaOwner() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            Range range = activeRange(owner, institution, 1, 1000);
            UUID document = issue(owner, institution, range, 1);

            for (String change : List.of("receiver_name = 'Otro'", "receiver_rtn_encrypted = null", "grand_total = 116.00",
                    "content_hash = repeat('c', 64)", "payment_id = gen_random_uuid()", "issued_at = clock_timestamp()",
                    "sequence_number = 2", "cai = 'OTHER'", "issuer_address = 'Otra'", "issued_by = gen_random_uuid()")) {
                assertRefused(owner, "23001", "never changes",
                        () -> update(owner, "update invoicing_fiscal_document set " + change + " where id = ?", document));
            }
            assertRefused(owner, "23001", "never deleted",
                    () -> update(owner, "delete from invoicing_fiscal_document where id = ?", document));
            // The lines reference the document, so a plain TRUNCATE of it is refused by PostgreSQL itself; with CASCADE the
            // guard of the table answers.
            prove(owner);
            assertRefused(owner, "0A000", "referenced in a foreign key",
                    () -> owner.createStatement().execute("truncate invoicing_fiscal_document"));
            assertRefused(owner, "23001", "never",
                    () -> owner.createStatement().execute("truncate invoicing_fiscal_document cascade"));

            assertRefused(owner, "23001", "never changes", () -> update(owner,
                    "update invoicing_fiscal_document_line set description = 'Otro' where document_id = ?", document));
            assertRefused(owner, "23001", "never changes", () -> update(owner,
                    "update invoicing_fiscal_document_line set line_total = line_total where document_id = ?", document));
            assertRefused(owner, "23001", "never changes",
                    () -> update(owner, "delete from invoicing_fiscal_document_line where document_id = ?", document));
            assertRefused(owner, "23001", "never changes",
                    () -> owner.createStatement().execute("truncate invoicing_fiscal_document_line"));

            // Only the status moves, forward, from issued. V53 (the credit note) closed the move to voided until the cut of
            // the voiding gives it a record, and the move to credited needs a credit note of the invoice (see
            // InvoicingCreditNoteSchemaIT), so no status moves by itself.
            assertRefused(owner, "23001", "not allowed",
                    () -> update(owner, "update invoicing_fiscal_document set status = 'voided' where id = ?", document));
            assertRefused(owner, "23001", "together with a credit note",
                    () -> update(owner, "update invoicing_fiscal_document set status = 'credited' where id = ?", document));
            owner.rollback();
        }
    }

    // --- Privileges, the counter and the row-level security ---

    @Test
    void theApplicationRoleInsertsAndReadsButNeverUpdatesNorDeletesADocumentAndMovesTheCounterForwardOnly()
            throws SQLException {
        UUID institution = UUID.randomUUID();
        Range range;
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            range = activeRange(owner, institution, 1, 3);
            owner.commit();
        }
        try (Connection admin = SharedPostgresContainer.connectionAs("confia_admin_app")) {
            admin.setAutoCommit(false);
            StaffRoleFixtures.fixInstitution(admin, institution);

            // The issuance: lock the row, move the counter, insert the document and its lines.
            assertThat(count(admin, "select count(*) from (select 1 from invoicing_cai_range where id = '" + range.id()
                    + "' for update) locked")).isEqualTo(1);
            UUID document = issue(admin, institution, range, 1);
            prove(admin);
            assertThat(count(admin, "select current_number from invoicing_cai_range")).isEqualTo(1);

            SQLException back = rejected(admin, () -> update(admin,
                    "update invoicing_cai_range set current_number = 0 where id = ?", range.id()));
            assertThat(back.getSQLState()).isEqualTo("23001");
            assertThat(back.getMessage()).contains("never goes back");
            // What the SAR authorized is still out of reach of the application role.
            for (String change : List.of("cai = 'OTRO'", "range_to = 99", "issuance_deadline = date '2099-12-30'")) {
                SQLException e = rejected(admin,
                        () -> update(admin, "update invoicing_cai_range set " + change + " where id = ?", range.id()));
                assertThat(e.getSQLState()).as(change).isEqualTo("42501");
            }
            // The last number goes together with the move to exhausted, which the status grant of V51 allows.
            update(admin, "update invoicing_cai_range set current_number = 3, status = 'exhausted' where id = ?", range.id());
            assertThat(textOf(admin, "select status from invoicing_cai_range")).isEqualTo("exhausted");

            for (String sql : List.of("update invoicing_fiscal_document set receiver_name = 'x'", "delete from invoicing_fiscal_document",
                    "truncate invoicing_fiscal_document", "update invoicing_fiscal_document_line set description = 'x'",
                    "delete from invoicing_fiscal_document_line", "truncate invoicing_fiscal_document_line")) {
                SQLException e = rejected(admin, () -> admin.createStatement().execute(sql));
                assertThat(e.getSQLState()).as(sql).isEqualTo("42501");
            }
            assertThat(count(admin, "select count(*) from invoicing_fiscal_document where id = '" + document + "'"))
                    .isEqualTo(1);
            admin.rollback();
        }
    }

    @Test
    void anInstitutionNeverReadsNorWritesTheDocumentsOfAnother() throws SQLException {
        UUID mine = UUID.randomUUID();
        UUID theirs = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(mine)) {
            issue(owner, mine, activeRange(owner, mine, 1, 100), 1);
            owner.commit();
        }
        try (Connection admin = SharedPostgresContainer.connectionAs("confia_admin_app")) {
            admin.setAutoCommit(false);
            StaffRoleFixtures.fixInstitution(admin, theirs);
            assertThat(count(admin, "select count(*) from invoicing_fiscal_document")).isZero();
            assertThat(count(admin, "select count(*) from invoicing_fiscal_document_line")).isZero();

            // Not even by naming the other institution in the row. The guard of the document cannot see the range of the
            // other institution either, so it answers before the policy does; both refuse.
            UUID document = UUID.randomUUID();
            SQLException forged = rejected(admin, () -> insertDocument(admin,
                    documentColumns(mine, document, new Range(UUID.randomUUID(), "E1", 1, 100), 1, UUID.randomUUID())));
            assertThat(forged.getSQLState()).isIn("42501", "23503");
            SQLException forgedLine = rejected(admin, () -> insertLine(admin, lineColumns(mine, document, 1)));
            assertThat(forgedLine.getSQLState()).isEqualTo("42501");

            StaffRoleFixtures.fixInstitution(admin, mine);
            assertThat(count(admin, "select count(*) from invoicing_fiscal_document")).isEqualTo(1);
            assertThat(count(admin, "select count(*) from invoicing_fiscal_document_line")).isEqualTo(1);
            admin.rollback();
        }
        try (Connection admin = SharedPostgresContainer.connectionAs("confia_admin_app")) {
            admin.setAutoCommit(false);
            assertThat(count(admin, "select count(*) from invoicing_fiscal_document")).as("no institution fixed").isZero();
            admin.rollback();
        }
    }

    @Test
    void theReadOnlyRoleReadsEverythingButTheEncryptedRtnAndWritesNothingAndThePortalRoleCannotEvenSelect()
            throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            issue(owner, institution, activeRange(owner, institution, 1, 100), 1);
            owner.commit();
        }
        try (Connection readonly = SharedPostgresContainer.connectionAs("confia_readonly")) {
            readonly.setAutoCommit(false);
            StaffRoleFixtures.fixInstitution(readonly, institution);
            assertThat(count(readonly, "select count(*) from invoicing_fiscal_document")).isEqualTo(1);
            assertThat(textOf(readonly, "select receiver_name || ' ' || content_hash from invoicing_fiscal_document"))
                    .startsWith("Maria Perez ");
            assertThat(count(readonly, "select count(*) from invoicing_fiscal_document_line")).isEqualTo(1);
            SQLException rtn = rejected(readonly, () -> readonly.createStatement()
                    .executeQuery("select receiver_rtn_encrypted from invoicing_fiscal_document"));
            assertThat(rtn.getSQLState()).isEqualTo("42501");
            SQLException star = rejected(readonly,
                    () -> readonly.createStatement().executeQuery("select * from invoicing_fiscal_document"));
            assertThat(star.getSQLState()).isEqualTo("42501");
            SQLException write = rejected(readonly,
                    () -> update(readonly, "update invoicing_fiscal_document_line set description = 'x'"));
            assertThat(write.getSQLState()).isEqualTo("42501");
            readonly.rollback();
        }
        try (Connection portal = SharedPostgresContainer.connectionAs("confia_portal_app")) {
            portal.setAutoCommit(false);
            StaffRoleFixtures.fixInstitution(portal, institution);
            for (String table : List.of("invoicing_fiscal_document", "invoicing_fiscal_document_line")) {
                SQLException read = rejected(portal,
                        () -> portal.createStatement().executeQuery("select count(*) from " + table));
                assertThat(read.getSQLState()).as(table).isEqualTo("42501");
            }
            portal.rollback();
        }
    }
}
