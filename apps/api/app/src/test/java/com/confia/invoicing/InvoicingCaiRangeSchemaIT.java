package com.confia.invoicing;

import static org.assertj.core.api.Assertions.assertThat;

import com.confia.support.CommittingPostgresIntegrationTest;
import com.confia.support.SharedPostgresContainer;
import com.confia.support.StaffRoleFixtures;
import java.io.IOException;
import java.io.StringReader;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.postgresql.PGConnection;

/**
 * The table of the CAI ranges (V51) against a real PostgreSQL (docs/cortes/invoicing-cai-ranges.md): the checks, the
 * exclusion of overlapping numbers, the single active range, the dual control, the immutability of what the SAR
 * authorized and the refusal of every delete, the row-level security and the privileges. Constraint rejections run as
 * {@code confia_owner}, which holds every privilege, so what refuses the row is the constraint or the trigger under test and
 * never a missing grant; the grants have their own tests as {@code confia_admin_app}. The CAI and the codes are inputs of the
 * cases, not real fiscal values.
 */
class InvoicingCaiRangeSchemaIT extends CommittingPostgresIntegrationTest {

    private static final UUID REGISTRANT = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private static final UUID APPROVER = UUID.fromString("00000000-0000-0000-0000-0000000000b2");

    private interface SqlAction {
        void run() throws SQLException;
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

    /**
     * A range with the given combination and numbers. Every range is born pending (the insert guard says so); an active one
     * is then activated by the approver, the way the application does it.
     */
    private static UUID range(Connection c, UUID institution, String establishment, String point, String type, long from,
            long to, String status) throws SQLException {
        UUID id = UUID.randomUUID();
        boolean active = status.equals("active");
        update(c, """
                insert into invoicing_cai_range (institution_id, id, cai, document_type, establishment_code,
                    emission_point_code, range_from, range_to, current_number, authorized_on, issuance_deadline, status,
                    registered_by)
                values (?, ?, 'ABC-123', ?, ?, ?, ?, ?, ? - 1, date '2026-11-30', date '2027-11-30', ?, ?)
                """, institution, id, type, establishment, point, from, to, from, active ? "pending" : status, REGISTRANT);
        if (active) {
            update(c, """
                    update invoicing_cai_range set status = 'active', activated_by = ?, activated_at = clock_timestamp()
                     where institution_id = ? and id = ?
                    """, APPROVER, institution, id);
        }
        return id;
    }

    private static UUID range(Connection c, UUID institution, long from, long to) throws SQLException {
        return range(c, institution, "001", "001", "invoice", from, to, "pending");
    }

    private static String text(Connection c, String sql) throws SQLException {
        try (ResultSet rows = c.createStatement().executeQuery(sql)) {
            rows.next();
            return rows.getString(1);
        }
    }

    private static void assertRefused(Connection c, String sqlState, String constraint, SqlAction statement)
            throws SQLException {
        SQLException e = rejected(c, statement);
        assertThat(e.getSQLState()).isEqualTo(sqlState);
        assertThat(e.getMessage()).contains(constraint);
    }

    // --- Checks ---

    @Test
    void theBoundsTheCurrentNumberAndTheDatesAreChecked() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            assertRefused(owner, "23514", "invoicing_cai_range_bounds_chk", () -> range(owner, institution, 10, 9));
            assertRefused(owner, "23514", "invoicing_cai_range_bounds_chk", () -> range(owner, institution, 0, 9));
            assertRefused(owner, "23514", "invoicing_cai_range_bounds_chk",
                    () -> range(owner, institution, 1, 9_007_199_254_740_992L));
            range(owner, institution, 7, 7);
            range(owner, institution, 8, 9_007_199_254_740_991L);
            UUID id = range(owner, institution, "002", "001", "invoice", 1, 100, "pending");
            assertRefused(owner, "23514", "invoicing_cai_range_current_chk",
                    () -> update(owner, "update invoicing_cai_range set current_number = 101 where id = ?", id));
            // Going back is the trigger's to refuse (it runs before the CHECK); going past the end is the CHECK's.
            assertRefused(owner, "23001", "never goes back",
                    () -> update(owner, "update invoicing_cai_range set current_number = -1 where id = ?", id));
            assertRefused(owner, "23514", "invoicing_cai_range_dates_chk", () -> update(owner, """
                    insert into invoicing_cai_range (institution_id, id, cai, document_type, establishment_code,
                        emission_point_code, range_from, range_to, current_number, authorized_on, issuance_deadline,
                        registered_by)
                    values (?, gen_random_uuid(), 'ABC', 'invoice', '009', '009', 1, 2, 0, date '2026-11-30',
                        date '2026-11-30', ?)
                    """, institution, REGISTRANT));
            owner.rollback();
        }
    }

    @Test
    void theCaiTheCodesTheTypeAndTheStatusAreWhitelisted() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            for (String cai : List.of("", "A B", "A_B", "=A", "A\n", "A".repeat(51))) {
                SQLException e = rejected(owner, () -> update(owner, """
                        insert into invoicing_cai_range (institution_id, id, cai, document_type, establishment_code,
                            emission_point_code, range_from, range_to, current_number, authorized_on, issuance_deadline,
                            registered_by)
                        values (?, gen_random_uuid(), ?, 'invoice', '001', '001', 1, 2, 0, date '2026-11-30',
                            date '2027-11-30', ?)
                        """, institution, cai, REGISTRANT));
                assertThat(e.getSQLState()).as("cai %s", cai).isIn("23514", "22001");
            }
            assertRefused(owner, "23514", "invoicing_cai_range_type_chk",
                    () -> range(owner, institution, "001", "001", "ticket", 1, 2, "pending"));
            assertRefused(owner, "23514", "invoicing_cai_range_codes_chk",
                    () -> range(owner, institution, "0 1", "001", "invoice", 1, 2, "pending"));
            // An unknown status never reaches the CHECK on an insert: the guard refuses every status but pending first.
            assertRefused(owner, "23514", "born pending",
                    () -> range(owner, institution, "001", "001", "invoice", 1, 2, "approved"));
            owner.rollback();
        }
    }

    @Test
    void theRegistrantNeverActivatesAndASuspensionNeedsItsThreeFieldsAndANonBlankReason() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            UUID id = range(owner, institution, 1, 10);

            assertRefused(owner, "23514", "invoicing_cai_range_dual_control_chk", () -> update(owner, """
                    update invoicing_cai_range set status = 'active', activated_by = registered_by,
                        activated_at = clock_timestamp() where id = ?
                    """, id));
            assertRefused(owner, "23514", "invoicing_cai_range_active_chk",
                    () -> update(owner, "update invoicing_cai_range set status = 'active' where id = ?", id));
            assertRefused(owner, "23514", "invoicing_cai_range_suspension_chk",
                    () -> update(owner, "update invoicing_cai_range set status = 'suspended' where id = ?", id));
            assertRefused(owner, "23514", "invoicing_cai_range_suspension_chk", () -> update(owner, """
                    update invoicing_cai_range set status = 'suspended', suspended_by = ?, suspended_at = clock_timestamp(),
                        suspension_reason = '   ' where id = ?
                    """, APPROVER, id));
            update(owner, """
                    update invoicing_cai_range set status = 'suspended', suspended_by = ?, suspended_at = clock_timestamp(),
                        suspension_reason = 'Motivo' where id = ?
                    """, APPROVER, id);
            owner.rollback();
        }
    }

    // --- Overlap and the single active range ---

    @Test
    void twoRangesOfTheSameCombinationNeverShareANumberWhateverTheirStatusButOtherCombinationsAndInstitutionsMay()
            throws SQLException {
        UUID institution = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            range(owner, institution, 100, 200);
            update(owner, """
                    update invoicing_cai_range set status = 'suspended', suspended_by = ?, suspended_at = clock_timestamp(),
                        suspension_reason = 'Motivo'
                    """, APPROVER);

            for (long[] bounds : new long[][] {{100, 200}, {150, 160}, {50, 100}, {200, 300}, {1, 1000}}) {
                SQLException e = rejected(owner, () -> range(owner, institution, bounds[0], bounds[1]));
                assertThat(e.getSQLState()).as("%d..%d", bounds[0], bounds[1]).isEqualTo("23P01");
                assertThat(e.getMessage()).contains("invoicing_cai_range_overlap_excl");
            }
            range(owner, institution, 50, 99);
            range(owner, institution, 201, 300);
            range(owner, institution, "002", "001", "invoice", 100, 200, "pending");
            range(owner, institution, "001", "002", "invoice", 100, 200, "pending");
            range(owner, institution, "001", "001", "credit_note", 100, 200, "pending");
            StaffRoleFixtures.fixInstitution(owner, other);
            range(owner, other, 100, 200);
            owner.rollback();
        }
    }

    @Test
    void atMostOneRangeOfACombinationIsActiveAndASuspendedOneFreesIt() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            UUID first = range(owner, institution, "001", "001", "invoice", 1, 10, "active");
            UUID second = range(owner, institution, 11, 20);
            range(owner, institution, "002", "001", "invoice", 1, 10, "active");

            SQLException e = rejected(owner, () -> update(owner, """
                    update invoicing_cai_range set status = 'active', activated_by = ?, activated_at = clock_timestamp()
                     where id = ?
                    """, APPROVER, second));
            assertThat(e.getSQLState()).isEqualTo("23505");
            assertThat(e.getMessage()).contains("invoicing_cai_range_one_active_uq");
            update(owner, """
                    update invoicing_cai_range set status = 'suspended', suspended_by = ?, suspended_at = clock_timestamp(),
                        suspension_reason = 'Motivo' where id = ?
                    """, APPROVER, first);
            update(owner, """
                    update invoicing_cai_range set status = 'active', activated_by = ?, activated_at = clock_timestamp()
                     where id = ?
                    """, APPROVER, second);
            assertThat(count(owner, "select count(*) from invoicing_cai_range where status = 'active'")).isEqualTo(2);
            owner.rollback();
        }
    }

    // --- Immutability and no delete: even the owner of the schema ---

    @Test
    void whatTheSarAuthorizedNeverChangesNoRowIsDeletedAndTheStatusAndTheCurrentNumberOnlyMoveForward()
            throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            UUID id = range(owner, institution, 1, 100);

            for (String change : List.of("cai = 'OTRO'", "document_type = 'receipt'", "establishment_code = '009'",
                    "emission_point_code = '009'", "range_from = 2", "range_to = 99",
                    "authorized_on = date '2026-11-29'", "issuance_deadline = date '2027-12-31'",
                    "registered_by = gen_random_uuid()", "created_at = clock_timestamp()",
                    "institution_id = gen_random_uuid()", "id = gen_random_uuid()")) {
                SQLException e = rejected(owner,
                        () -> update(owner, "update invoicing_cai_range set " + change + " where id = ?", id));
                assertThat(e.getSQLState()).as(change).isEqualTo("23001");
            }
            SQLException delete = rejected(owner, () -> owner.createStatement().execute("delete from invoicing_cai_range"));
            assertThat(delete.getSQLState()).isEqualTo("23001");
            // Since V52 the documents reference the ranges, so a plain TRUNCATE is refused by PostgreSQL itself (0A000);
            // with CASCADE the guard of the table answers.
            SQLException plainTruncate = rejected(owner,
                    () -> owner.createStatement().execute("truncate invoicing_cai_range"));
            assertThat(plainTruncate.getSQLState()).as("plain TRUNCATE by the schema owner").isEqualTo("0A000");
            SQLException truncate = rejected(owner,
                    () -> owner.createStatement().execute("truncate invoicing_cai_range cascade"));
            assertThat(truncate.getSQLState()).as("TRUNCATE CASCADE by the schema owner").isEqualTo("23001");
            assertThat(count(owner, "select count(*) from invoicing_cai_range")).isEqualTo(1);

            update(owner, "update invoicing_cai_range set current_number = 10 where id = ?", id);
            SQLException back = rejected(owner,
                    () -> update(owner, "update invoicing_cai_range set current_number = 9 where id = ?", id));
            assertThat(back.getSQLState()).isEqualTo("23001");
            update(owner, """
                    update invoicing_cai_range set status = 'active', activated_by = ?, activated_at = clock_timestamp()
                     where id = ?
                    """, APPROVER, id);
            SQLException toPending = rejected(owner,
                    () -> update(owner, "update invoicing_cai_range set status = 'pending' where id = ?", id));
            assertThat(toPending.getSQLState()).isEqualTo("23001");
            owner.rollback();
        }
    }

    @Test
    void aSuspendedExhaustedOrExpiredRangeLeavesNoWayBackToActive() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            UUID suspended = range(owner, institution, 1, 10);
            update(owner, """
                    update invoicing_cai_range set status = 'suspended', suspended_by = ?, suspended_at = clock_timestamp(),
                        suspension_reason = 'Motivo' where id = ?
                    """, APPROVER, suspended);
            UUID exhausted = range(owner, institution, "001", "001", "invoice", 11, 20, "active");
            update(owner, "update invoicing_cai_range set status = 'exhausted', current_number = range_to where id = ?",
                    exhausted);

            SQLException reactivated = rejected(owner, () -> update(owner, """
                    update invoicing_cai_range set status = 'active', activated_by = ?, activated_at = clock_timestamp(),
                        suspended_by = null, suspended_at = null, suspension_reason = null where id = ?
                    """, APPROVER, suspended));
            SQLException reopened = rejected(owner,
                    () -> update(owner, "update invoicing_cai_range set status = 'active' where id = ?", exhausted));
            assertThat(reactivated.getSQLState()).isEqualTo("23001");
            assertThat(reopened.getSQLState()).isEqualTo("23001");
            owner.rollback();
        }
    }

    @Test
    void aRangeIsBornPendingUnusedAndAtVersionZeroEvenForTheSchemaOwner() throws SQLException {
        UUID institution = UUID.randomUUID();
        String insert = """
                insert into invoicing_cai_range (institution_id, id, cai, document_type, establishment_code,
                    emission_point_code, range_from, range_to, current_number, authorized_on, issuance_deadline, status,
                    registered_by, activated_by, activated_at, version)
                values (?, gen_random_uuid(), 'ABC', 'invoice', '001', '001', 10, 20, ?, date '2026-11-30',
                    date '2027-11-30', ?, ?, cast(? as uuid), case when ? then clock_timestamp() end, ?)
                """;
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            assertRefused(owner, "23514", "born pending",
                    () -> update(owner, insert, institution, 9L, "active", REGISTRANT, APPROVER.toString(), true, 0L));
            assertRefused(owner, "23514", "born pending",
                    () -> update(owner, insert, institution, 20L, "exhausted", REGISTRANT, APPROVER.toString(), true, 0L));
            assertRefused(owner, "23514", "born unused",
                    () -> update(owner, insert, institution, 15L, "pending", REGISTRANT, null, false, 0L));
            assertRefused(owner, "23514", "born at version zero",
                    () -> update(owner, insert, institution, 9L, "pending", REGISTRANT, null, false, 7L));
            update(owner, insert, institution, 9L, "pending", REGISTRANT, null, false, 0L);
            assertThat(count(owner, "select count(*) from invoicing_cai_range")).isEqualTo(1);
            owner.rollback();
        }
    }

    @Test
    void theVersionAndTheLastChangeOfARangeNeverGoBack() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            UUID id = range(owner, institution, 1, 100);
            update(owner, """
                    update invoicing_cai_range set version = 2, updated_at = updated_at + interval '1 minute' where id = ?
                    """, id);

            assertRefused(owner, "23001", "never go back",
                    () -> update(owner, "update invoicing_cai_range set version = 1 where id = ?", id));
            assertRefused(owner, "23001", "never go back", () -> update(owner,
                    "update invoicing_cai_range set updated_at = updated_at - interval '1 second' where id = ?", id));
            update(owner, "update invoicing_cai_range set version = 2 where id = ?", id);
            update(owner, """
                    update invoicing_cai_range set version = 3, updated_at = updated_at + interval '1 second' where id = ?
                    """, id);
            owner.rollback();
        }
    }

    // --- Privileges and row-level security ---

    @Test
    void theApplicationRoleRegistersAndMovesTheLifeCycleButCannotTouchWhatTheSarAuthorizedNorDelete()
            throws SQLException {
        UUID institution = UUID.randomUUID();
        UUID id;
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            id = range(owner, institution, 1, 100);
            owner.commit();
        }
        try (Connection admin = SharedPostgresContainer.connectionAs("confia_admin_app")) {
            admin.setAutoCommit(false);
            StaffRoleFixtures.fixInstitution(admin, institution);

            for (String change : List.of("cai = 'OTRO'", "range_to = 99", "issuance_deadline = date '2027-12-31'",
                    "registered_by = gen_random_uuid()", "created_at = clock_timestamp()",
                    "institution_id = gen_random_uuid()")) {
                SQLException e = rejected(admin,
                        () -> update(admin, "update invoicing_cai_range set " + change + " where id = ?", id));
                assertThat(e.getSQLState()).as(change).isEqualTo("42501");
            }
            SQLException delete = rejected(admin, () -> admin.createStatement().execute("delete from invoicing_cai_range"));
            SQLException truncate = rejected(admin,
                    () -> admin.createStatement().execute("truncate invoicing_cai_range"));
            assertThat(delete.getSQLState()).as("DELETE").isEqualTo("42501");
            assertThat(truncate.getSQLState()).as("TRUNCATE").isEqualTo("42501");

            SQLException bornActive = rejected(admin, () -> update(admin, """
                    insert into invoicing_cai_range (institution_id, id, cai, document_type, establishment_code,
                        emission_point_code, range_from, range_to, current_number, authorized_on, issuance_deadline,
                        status, registered_by, activated_by, activated_at)
                    values (?, gen_random_uuid(), 'ABC', 'invoice', '001', '001', 300, 400, 299, date '2026-11-30',
                        date '2027-11-30', 'active', ?, ?, clock_timestamp())
                    """, institution, REGISTRANT, APPROVER));
            assertThat(bornActive.getSQLState()).as("INSERT of an active range").isEqualTo("23514");
            range(admin, institution, 101, 200);
            update(admin, """
                    update invoicing_cai_range set status = 'active', activated_by = ?, activated_at = clock_timestamp(),
                        version = 1, updated_at = clock_timestamp() where id = ?
                    """, APPROVER, id);
            SQLException versionBack = rejected(admin,
                    () -> update(admin, "update invoicing_cai_range set version = 0 where id = ?", id));
            assertThat(versionBack.getSQLState()).as("version back").isEqualTo("23001");
            assertThat(count(admin, "select count(*) from invoicing_cai_range where status = 'active'")).isEqualTo(1);
            admin.rollback();
        }
    }

    @Test
    void theApplicationRoleNeverInsertsARangePastPendingUnusedOrVersionZeroByAnyStatement() throws SQLException {
        UUID institution = UUID.randomUUID();
        String insert = """
                insert into invoicing_cai_range (institution_id, id, cai, document_type, establishment_code,
                    emission_point_code, range_from, range_to, current_number, authorized_on, issuance_deadline, status,
                    registered_by, activated_by, activated_at, suspended_by, suspended_at, suspension_reason, version)
                values (?, gen_random_uuid(), 'ABC', 'invoice', '001', '001', 10, 20, ?, date '2026-11-30',
                    date '2027-11-30', ?, ?, cast(? as uuid), case when ? then clock_timestamp() end, cast(? as uuid),
                    case when ? then clock_timestamp() end, ?, ?)
                """;
        String approver = APPROVER.toString();
        // status, current number, activated by, activated, suspended by, suspended, reason, version, expected message
        Object[][] cases = {
                {"active", 9L, approver, true, null, false, null, 0L, "born pending"},
                {"suspended", 9L, null, false, approver, true, "Robada", 0L, "born pending"},
                {"suspended", 9L, approver, true, approver, true, "Robada", 0L, "born pending"},
                {"exhausted", 20L, approver, true, null, false, null, 0L, "born pending"},
                {"expired", 12L, approver, true, null, false, null, 0L, "born pending"},
                {"pending", 10L, null, false, null, false, null, 0L, "born unused"},
                {"pending", 20L, null, false, null, false, null, 0L, "born unused"},
                {"pending", 9L, null, false, null, false, null, 1L, "born at version zero"},
        };
        try (Connection admin = SharedPostgresContainer.connectionAs("confia_admin_app")) {
            admin.setAutoCommit(false);
            StaffRoleFixtures.fixInstitution(admin, institution);
            for (Object[] k : cases) {
                SQLException e = rejected(admin, () -> update(admin, insert, institution, k[1], k[0], REGISTRANT, k[2],
                        k[3], k[4], k[5], k[6], k[7]));
                assertThat(e.getSQLState()).as("%s current=%s version=%s", k[0], k[1], k[7]).isEqualTo("23514");
                assertThat(e.getMessage()).contains((String) k[8]);
            }
            // A multi-row INSERT with one active row and an INSERT ... SELECT of an active row are refused whole.
            assertRefused(admin, "23514", "born pending", () -> update(admin, """
                    insert into invoicing_cai_range (institution_id, id, cai, document_type, establishment_code,
                        emission_point_code, range_from, range_to, current_number, authorized_on, issuance_deadline, status,
                        registered_by, activated_by, activated_at)
                    values (?, gen_random_uuid(), 'ABC', 'invoice', '010', '001', 1, 5, 0, date '2026-11-30',
                            date '2027-11-30', 'pending', ?, null, null),
                           (?, gen_random_uuid(), 'ABC', 'invoice', '011', '001', 1, 5, 0, date '2026-11-30',
                            date '2027-11-30', 'active', ?, ?, clock_timestamp())
                    """, institution, REGISTRANT, institution, REGISTRANT, APPROVER));
            assertRefused(admin, "23514", "born pending", () -> update(admin, """
                    insert into invoicing_cai_range (institution_id, id, cai, document_type, establishment_code,
                        emission_point_code, range_from, range_to, current_number, authorized_on, issuance_deadline, status,
                        registered_by, activated_by, activated_at)
                    select ?, gen_random_uuid(), 'ABC', 'invoice', '012', '001', 1, 5, 0, date '2026-11-30',
                           date '2027-11-30', 'active', ?, ?, clock_timestamp()
                    """, institution, REGISTRANT, APPROVER));
            // COPY FROM is refused as well: row-level security turns it away before any row trigger.
            Savepoint beforeCopy = admin.setSavepoint();
            SQLException copy = null;
            try {
                admin.unwrap(PGConnection.class).getCopyAPI().copyIn("""
                        copy invoicing_cai_range (institution_id, id, cai, document_type, establishment_code,
                            emission_point_code, range_from, range_to, current_number, authorized_on, issuance_deadline,
                            status, registered_by, activated_by, activated_at) from stdin with (format csv)
                        """, new StringReader(institution + "," + UUID.randomUUID()
                        + ",ABC,invoice,013,001,1,5,0,2026-11-30,2027-11-30,active," + REGISTRANT + "," + APPROVER
                        + ",2026-12-01T00:00:00Z\n"));
            } catch (SQLException e) {
                admin.rollback(beforeCopy);
                copy = e;
            } catch (IOException e) {
                throw new AssertionError(e);
            }
            assertThat(copy != null).as("COPY FROM of an active range is refused").isTrue();
            assertThat(copy.getSQLState()).isIn("0A000", "23514");
            assertThat(count(admin, "select count(*) from invoicing_cai_range")).as("nothing landed").isZero();

            update(admin, insert, institution, 9L, "pending", REGISTRANT, null, false, null, false, null, 0L);
            assertThat(count(admin, "select count(*) from invoicing_cai_range")).isEqualTo(1);
            admin.rollback();
        }
    }

    @Test
    void theApplicationRoleNeverMovesTheVersionNorTheLastChangeBackAndARefusalLeavesTheRowAsItWas()
            throws SQLException {
        UUID institution = UUID.randomUUID();
        UUID id;
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            id = range(owner, institution, 1, 100);
            owner.commit();
        }
        try (Connection admin = SharedPostgresContainer.connectionAs("confia_admin_app")) {
            admin.setAutoCommit(false);
            StaffRoleFixtures.fixInstitution(admin, institution);
            update(admin, """
                    update invoicing_cai_range set version = 3, updated_at = updated_at + interval '1 minute' where id = ?
                    """, id);
            String row = "select status || '|' || version || '|' || updated_at || '|' || coalesce(activated_by::text, '')"
                    + " from invoicing_cai_range";
            String before = text(admin, row);
            for (String change : List.of("version = 2", "version = 0",
                    "updated_at = updated_at - interval '1 microsecond'", "updated_at = '-infinity'",
                    "updated_at = timestamptz '2000-01-01'", "version = 2, updated_at = updated_at + interval '1 day'",
                    "version = 4, updated_at = updated_at - interval '1 second'",
                    "status = 'active', activated_by = '" + APPROVER + "', activated_at = clock_timestamp(), version = 1")) {
                assertRefused(admin, "23001", "never go back",
                        () -> update(admin, "update invoicing_cai_range set " + change + " where id = ?", id));
                assertThat(text(admin, row)).as("the row after " + change).isEqualTo(before);
            }
            update(admin, "update invoicing_cai_range set version = version, updated_at = updated_at where id = ?", id);
            update(admin, """
                    update invoicing_cai_range set status = 'active', activated_by = ?, activated_at = clock_timestamp(),
                        version = 4, updated_at = updated_at + interval '1 second' where id = ?
                    """, APPROVER, id);
            assertThat(text(admin, row)).startsWith("active|4|");
            admin.rollback();
        }
    }

    @Test
    void anInstitutionNeverReadsNorWritesTheRangesOfAnother() throws SQLException {
        UUID mine = UUID.randomUUID();
        UUID theirs = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(mine)) {
            range(owner, mine, 1, 100);
            owner.commit();
        }
        try (Connection admin = SharedPostgresContainer.connectionAs("confia_admin_app")) {
            admin.setAutoCommit(false);
            StaffRoleFixtures.fixInstitution(admin, theirs);

            assertThat(count(admin, "select count(*) from invoicing_cai_range")).isZero();
            SQLException forged = rejected(admin, () -> range(admin, mine, 500, 600));
            assertThat(forged.getSQLState()).isEqualTo("42501");
            StaffRoleFixtures.fixInstitution(admin, mine);
            assertThat(count(admin, "select count(*) from invoicing_cai_range")).isEqualTo(1);
            admin.rollback();
        }
        try (Connection admin = SharedPostgresContainer.connectionAs("confia_admin_app")) {
            admin.setAutoCommit(false);
            assertThat(count(admin, "select count(*) from invoicing_cai_range")).as("no institution fixed").isZero();
            admin.rollback();
        }
    }

    @Test
    void theReadOnlyRoleOnlyReadsAndThePortalRoleCannotEvenSelect() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            range(owner, institution, 1, 100);
            owner.commit();
        }
        try (Connection readonly = SharedPostgresContainer.connectionAs("confia_readonly")) {
            readonly.setAutoCommit(false);
            StaffRoleFixtures.fixInstitution(readonly, institution);
            assertThat(count(readonly, "select count(*) from invoicing_cai_range")).isEqualTo(1);
            SQLException write = rejected(readonly, () -> range(readonly, institution, 101, 200));
            assertThat(write.getSQLState()).isEqualTo("42501");
            readonly.rollback();
        }
        try (Connection portal = SharedPostgresContainer.connectionAs("confia_portal_app")) {
            portal.setAutoCommit(false);
            StaffRoleFixtures.fixInstitution(portal, institution);
            SQLException read = rejected(portal,
                    () -> portal.createStatement().executeQuery("select count(*) from invoicing_cai_range"));
            assertThat(read.getSQLState()).isEqualTo("42501");
            portal.rollback();
        }
    }
}
