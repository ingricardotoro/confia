package com.confia.collections;

import static org.assertj.core.api.Assertions.assertThat;

import com.confia.support.CommittingPostgresIntegrationTest;
import com.confia.support.SharedPostgresContainer;
import com.confia.support.StaffRoleFixtures;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Savepoint;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The tables of the late-fee rules (V57) against a real PostgreSQL (docs/cortes/collections-dunning-rules.md): the checks, the dual
 * control, the single active rule, the immutability of the terms and the refusal of every delete, the life cycle that only moves
 * forward, the exempt scholarships, the row-level security and the privileges. Constraint rejections run as {@code confia_owner}, which
 * holds every privilege, so what refuses the row is the constraint or the trigger under test and never a missing grant; the grants have
 * their own tests as {@code confia_admin_app}.
 */
class CollectionsDunningRuleSchemaIT extends CommittingPostgresIntegrationTest {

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

    private static void assertRefused(Connection c, String sqlState, String constraint, SqlAction statement) throws SQLException {
        SQLException e = rejected(c, statement);
        assertThat(e.getSQLState()).isEqualTo(sqlState);
        assertThat(e.getMessage()).contains(constraint);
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

    /** A pending fixed rule of 50.00 with a cap of 200.00 that starts on the given day. */
    private static UUID rule(Connection c, UUID institution, String validFrom) throws SQLException {
        UUID id = UUID.randomUUID();
        update(c, """
                insert into collections_dunning_rule (institution_id, id, grace_days, fee_type, fixed_fee_amount, cap_amount,
                    currency, valid_from, registered_by)
                values (?, ?, 5, 'fixed', 50, 200, 'HNL', cast(? as date), ?)
                """, institution, id, validFrom, REGISTRANT);
        return id;
    }

    private static UUID rule(Connection c, UUID institution) throws SQLException {
        return rule(c, institution, "2027-02-01");
    }

    private static void activate(Connection c, UUID id) throws SQLException {
        update(c, """
                update collections_dunning_rule set status = 'active', activated_by = ?, activated_at = clock_timestamp(),
                    version = version + 1, updated_at = clock_timestamp() where id = ?
                """, APPROVER, id);
    }

    private static void close(Connection c, UUID id) throws SQLException {
        update(c, """
                update collections_dunning_rule set status = 'closed', closed_at = clock_timestamp(),
                    valid_to = date '2027-03-01', version = version + 1, updated_at = clock_timestamp() where id = ?
                """, id);
    }

    private static String insertWith(String columns, String values) {
        return "insert into collections_dunning_rule (institution_id, id, valid_from, registered_by, " + columns
                + ") values (?, gen_random_uuid(), date '2027-02-01', ?, " + values + ")";
    }

    // --- Checks ---

    @Test
    void theGraceTheFeeTheCapTheCurrencyAndTheDatesAreChecked() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            assertRefused(owner, "23514", "collections_dunning_rule_grace_chk", () -> update(owner,
                    insertWith("grace_days, fee_type, fixed_fee_amount, cap_amount, currency", "-1, 'fixed', 5, 10, 'HNL'"),
                    institution, REGISTRANT));
            assertRefused(owner, "23514", "collections_dunning_rule_grace_chk", () -> update(owner,
                    insertWith("grace_days, fee_type, fixed_fee_amount, cap_amount, currency", "366, 'fixed', 5, 10, 'HNL'"),
                    institution, REGISTRANT));
            update(owner, insertWith("grace_days, fee_type, fixed_fee_amount, cap_amount, currency", "0, 'fixed', 5, 10, 'HNL'"),
                    institution, REGISTRANT);
            update(owner, insertWith("grace_days, fee_type, fixed_fee_amount, cap_amount, currency", "365, 'fixed', 5, 10, 'USD'"),
                    institution, REGISTRANT);
            assertRefused(owner, "23514", "collections_dunning_rule_currency_chk", () -> update(owner,
                    insertWith("grace_days, fee_type, fixed_fee_amount, cap_amount, currency", "1, 'fixed', 5, 10, 'EUR'"),
                    institution, REGISTRANT));
            assertRefused(owner, "23514", "collections_dunning_rule_cap_chk", () -> update(owner,
                    insertWith("grace_days, fee_type, fixed_fee_amount, cap_amount, currency", "1, 'fixed', 5, 0, 'HNL'"),
                    institution, REGISTRANT));
            assertRefused(owner, "23514", "collections_dunning_rule_cap_chk", () -> update(owner,
                    insertWith("grace_days, fee_type, fixed_fee_amount, cap_amount, currency", "1, 'fixed', 5, 10.005, 'HNL'"),
                    institution, REGISTRANT));
            assertRefused(owner, "23514", "collections_dunning_rule_fee_chk", () -> update(owner,
                    insertWith("grace_days, fee_type, fixed_fee_amount, cap_amount, currency", "1, 'fixed', 0, 10, 'HNL'"),
                    institution, REGISTRANT));
            assertRefused(owner, "23514", "collections_dunning_rule_fee_chk", () -> update(owner,
                    insertWith("grace_days, fee_type, fixed_fee_amount, cap_amount, currency", "1, 'fixed', 5.001, 10, 'HNL'"),
                    institution, REGISTRANT));
            assertRefused(owner, "23514", "collections_dunning_rule_fee_chk", () -> update(owner,
                    insertWith("grace_days, fee_type, percentage, cap_amount, currency", "1, 'percentage', 0, 10, 'HNL'"),
                    institution, REGISTRANT));
            assertRefused(owner, "23514", "collections_dunning_rule_fee_chk", () -> update(owner,
                    insertWith("grace_days, fee_type, percentage, cap_amount, currency", "1, 'percentage', 100.0001, 10, 'HNL'"),
                    institution, REGISTRANT));
            assertRefused(owner, "23514", "collections_dunning_rule_fee_chk", () -> update(owner,
                    insertWith("grace_days, fee_type, fixed_fee_amount, percentage, cap_amount, currency",
                            "1, 'percentage', 5, 5, 10, 'HNL'"), institution, REGISTRANT));
            assertRefused(owner, "23514", "collections_dunning_rule_fee_chk", () -> update(owner,
                    insertWith("grace_days, fee_type, cap_amount, currency", "1, 'fixed', 10, 'HNL'"), institution, REGISTRANT));
            update(owner, insertWith("grace_days, fee_type, percentage, cap_amount, currency",
                    "1, 'percentage', 100, 10, 'HNL'"), institution, REGISTRANT);
            update(owner, insertWith("grace_days, fee_type, percentage, cap_amount, currency",
                    "1, 'percentage', 0.0001, 10, 'HNL'"), institution, REGISTRANT);
            assertRefused(owner, "23514", "collections_dunning_rule_dates_chk", () -> update(owner,
                    "insert into collections_dunning_rule (institution_id, id, grace_days, fee_type, fixed_fee_amount, cap_amount,"
                            + " currency, valid_from, registered_by) values (?, gen_random_uuid(), 1, 'fixed', 5, 10, 'HNL',"
                            + " date '1999-12-31', ?)", institution, REGISTRANT));
            assertRefused(owner, "23514", "born pending", () -> update(owner,
                    insertWith("grace_days, fee_type, fixed_fee_amount, cap_amount, currency, status",
                            "1, 'fixed', 5, 10, 'HNL', 'suspended'"), institution, REGISTRANT));
            owner.rollback();
        }
    }

    // --- Dual control and the single active rule ---

    @Test
    void theRegistrantNeverActivatesAndWhatEachStatusSaysAboutWhoDidWhatIsChecked() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            UUID id = rule(owner, institution);

            assertRefused(owner, "23514", "collections_dunning_rule_dual_control_chk", () -> update(owner, """
                    update collections_dunning_rule set status = 'active', activated_by = registered_by,
                        activated_at = clock_timestamp(), version = 1 where id = ?
                    """, id));
            assertRefused(owner, "23514", "collections_dunning_rule_life_chk", () -> update(owner,
                    "update collections_dunning_rule set status = 'active', version = 1 where id = ?", id));
            assertRefused(owner, "23001", "moves only with its status", () -> update(owner,
                    "update collections_dunning_rule set activated_by = ?, activated_at = clock_timestamp() where id = ?", APPROVER, id));
            assertRefused(owner, "23514", "collections_dunning_rule_life_chk", () -> update(owner, """
                    update collections_dunning_rule set status = 'discarded', discarded_by = ?, discarded_at = clock_timestamp(),
                        activated_by = ?, activated_at = clock_timestamp(), version = 1 where id = ?
                    """, APPROVER, APPROVER, id));
            activate(owner, id);
            assertThat(count(owner, "select count(*) from collections_dunning_rule where status = 'active'")).isEqualTo(1);
            owner.rollback();
        }
    }

    @Test
    void atMostOneRuleOfAnInstitutionIsActiveAndClosingItFreesTheSlot() throws SQLException {
        UUID institution = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            UUID first = rule(owner, institution, "2027-02-01");
            UUID second = rule(owner, institution, "2027-03-01");
            activate(owner, first);

            assertRefused(owner, "23505", "collections_dunning_rule_one_active_uq", () -> activate(owner, second));
            close(owner, first);
            activate(owner, second);
            assertThat(count(owner, "select count(*) from collections_dunning_rule where status = 'active'")).isEqualTo(1);
            owner.rollback();
        }
        try (Connection owner = StaffRoleFixtures.ownerTransaction(other)) {
            UUID elsewhere = rule(owner, other);
            activate(owner, elsewhere);
            assertThat(count(owner, "select count(*) from collections_dunning_rule where status = 'active'"))
                    .as("another institution has its own active rule").isEqualTo(1);
            owner.rollback();
        }
    }

    // --- Immutability and the life cycle ---

    @Test
    void theTermsOfARuleNeverChangeAndNoRowIsDeletedOrTruncated() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            UUID id = rule(owner, institution);
            for (String change : new String[] {"grace_days = 6", "fee_type = 'percentage', fixed_fee_amount = null, percentage = 5",
                    "fixed_fee_amount = 60", "cap_amount = 300", "currency = 'USD'", "valid_from = date '2027-02-02'",
                    "registered_by = gen_random_uuid()", "created_at = clock_timestamp() + interval '1 day'",
                    "institution_id = gen_random_uuid()", "id = gen_random_uuid()"}) {
                assertRefused(owner, "23001", "never change", () -> update(owner,
                        "update collections_dunning_rule set " + change + " where id = ?", id));
            }
            assertRefused(owner, "23001", "never deleted", () -> update(owner, "delete from collections_dunning_rule where id = ?", id));
            assertThat(rejected(owner, () -> owner.createStatement().execute("truncate collections_dunning_rule")).getSQLState())
                    .as("TRUNCATE is refused (the foreign key of the exemptions, or the statement trigger)")
                    .isIn("23001", "0A000");
            assertThat(count(owner, "select count(*) from collections_dunning_rule")).isEqualTo(1);
            owner.rollback();
        }
    }

    @Test
    void aRuleIsBornPendingAtVersionZeroEvenForTheSchemaOwner() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            assertRefused(owner, "23514", "born pending", () -> update(owner, insertWith(
                    "grace_days, fee_type, fixed_fee_amount, cap_amount, currency, status, activated_by, activated_at",
                    "1, 'fixed', 5, 10, 'HNL', 'active', ?, clock_timestamp()"), institution, REGISTRANT, APPROVER));
            assertRefused(owner, "23514", "born at version zero", () -> update(owner, insertWith(
                    "grace_days, fee_type, fixed_fee_amount, cap_amount, currency, version", "1, 'fixed', 5, 10, 'HNL', 3"),
                    institution, REGISTRANT));
            assertThat(count(owner, "select count(*) from collections_dunning_rule")).isZero();
            owner.rollback();
        }
    }

    @Test
    void theStatusOnlyMovesForwardAndAClosedOrDiscardedRuleHasNoWayBack() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            UUID pending = rule(owner, institution);
            assertRefused(owner, "23001", "not allowed", () -> close(owner, pending));

            UUID discarded = rule(owner, institution);
            update(owner, """
                    update collections_dunning_rule set status = 'discarded', discarded_by = ?, discarded_at = clock_timestamp(),
                        version = 1, updated_at = clock_timestamp() where id = ?
                    """, APPROVER, discarded);
            assertRefused(owner, "23001", "not allowed", () -> activate(owner, discarded));
            assertRefused(owner, "23001", "not allowed", () -> update(owner,
                    "update collections_dunning_rule set status = 'pending' where id = ?", discarded));

            UUID active = rule(owner, institution);
            activate(owner, active);
            assertRefused(owner, "23001", "not allowed", () -> update(owner,
                    "update collections_dunning_rule set status = 'pending' where id = ?", active));
            assertRefused(owner, "23001", "not allowed", () -> update(owner, """
                    update collections_dunning_rule set status = 'discarded', discarded_by = ?, discarded_at = clock_timestamp()
                     where id = ?
                    """, APPROVER, active));
            assertRefused(owner, "23001", "moves only with its status", () -> update(owner,
                    "update collections_dunning_rule set activated_by = gen_random_uuid() where id = ?", active));
            assertRefused(owner, "23001", "never changes", () -> update(owner, """
                    update collections_dunning_rule set status = 'closed', closed_at = clock_timestamp(), valid_to = date '2027-03-01',
                        activated_by = gen_random_uuid(), version = 5, updated_at = clock_timestamp() where id = ?
                    """, active));
            close(owner, active);
            assertRefused(owner, "23001", "not allowed", () -> activate(owner, active));
            assertRefused(owner, "23001", "moves only with its status", () -> update(owner,
                    "update collections_dunning_rule set valid_to = date '2027-04-01' where id = ?", active));
            owner.rollback();
        }
    }

    @Test
    void theVersionAndTheLastChangeOfARuleNeverGoBack() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            UUID id = rule(owner, institution);
            activate(owner, id);

            assertRefused(owner, "23001", "never go back",
                    () -> update(owner, "update collections_dunning_rule set version = 0 where id = ?", id));
            assertRefused(owner, "23001", "never go back", () -> update(owner,
                    "update collections_dunning_rule set updated_at = updated_at - interval '1 second' where id = ?", id));
            owner.rollback();
        }
    }

    // --- Privileges and row-level security ---

    @Test
    void theApplicationRoleRegistersAndMovesTheLifeCycleButCannotTouchTheTermsNorDelete() throws SQLException {
        UUID institution = UUID.randomUUID();
        UUID id;
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            id = rule(owner, institution);
            owner.commit();
        }
        try (Connection admin = SharedPostgresContainer.connectionAs("confia_admin_app")) {
            admin.setAutoCommit(false);
            StaffRoleFixtures.fixInstitution(admin, institution);

            for (String change : new String[] {"grace_days = 9", "fixed_fee_amount = 1", "cap_amount = 1", "currency = 'USD'",
                    "valid_from = date '2027-05-01'", "registered_by = gen_random_uuid()", "created_at = clock_timestamp()",
                    "institution_id = gen_random_uuid()"}) {
                SQLException e = rejected(admin,
                        () -> update(admin, "update collections_dunning_rule set " + change + " where id = ?", id));
                assertThat(e.getSQLState()).as(change).isEqualTo("42501");
            }
            assertThat(rejected(admin, () -> admin.createStatement().execute("delete from collections_dunning_rule")).getSQLState())
                    .as("DELETE").isEqualTo("42501");
            assertThat(rejected(admin, () -> admin.createStatement().execute("truncate collections_dunning_rule")).getSQLState())
                    .as("TRUNCATE").isEqualTo("42501");
            assertThat(rejected(admin, () -> admin.createStatement().execute("delete from collections_dunning_rule_exemption"))
                    .getSQLState()).as("DELETE exemption").isEqualTo("42501");
            activate(admin, id);
            assertThat(count(admin, "select count(*) from collections_dunning_rule where status = 'active'")).isEqualTo(1);
            admin.rollback();
        }
    }

    @Test
    void anInstitutionNeverReadsNorWritesTheRulesOfAnother() throws SQLException {
        UUID mine = UUID.randomUUID();
        UUID theirs = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(mine)) {
            rule(owner, mine);
            owner.commit();
        }
        try (Connection admin = SharedPostgresContainer.connectionAs("confia_admin_app")) {
            admin.setAutoCommit(false);
            StaffRoleFixtures.fixInstitution(admin, theirs);

            assertThat(count(admin, "select count(*) from collections_dunning_rule")).isZero();
            assertThat(count(admin, "select count(*) from collections_dunning_rule_exemption")).isZero();
            SQLException forged = rejected(admin, () -> rule(admin, mine));
            assertThat(forged.getSQLState()).isEqualTo("42501");
            StaffRoleFixtures.fixInstitution(admin, mine);
            assertThat(count(admin, "select count(*) from collections_dunning_rule")).isEqualTo(1);
            admin.rollback();
        }
        try (Connection admin = SharedPostgresContainer.connectionAs("confia_admin_app")) {
            admin.setAutoCommit(false);
            assertThat(count(admin, "select count(*) from collections_dunning_rule")).as("no institution fixed").isZero();
            admin.rollback();
        }
    }

    @Test
    void theReadOnlyRoleOnlyReadsAndThePortalRoleCannotEvenSelect() throws SQLException {
        UUID institution = UUID.randomUUID();
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution)) {
            rule(owner, institution);
            owner.commit();
        }
        try (Connection readonly = SharedPostgresContainer.connectionAs("confia_readonly")) {
            readonly.setAutoCommit(false);
            StaffRoleFixtures.fixInstitution(readonly, institution);
            assertThat(count(readonly, "select count(*) from collections_dunning_rule")).isEqualTo(1);
            SQLException write = rejected(readonly, () -> rule(readonly, institution));
            assertThat(write.getSQLState()).isEqualTo("42501");
            readonly.rollback();
        }
        try (Connection portal = SharedPostgresContainer.connectionAs("confia_portal_app")) {
            portal.setAutoCommit(false);
            StaffRoleFixtures.fixInstitution(portal, institution);
            SQLException read = rejected(portal,
                    () -> portal.createStatement().executeQuery("select count(*) from collections_dunning_rule"));
            assertThat(read.getSQLState()).isEqualTo("42501");
            SQLException readExemptions = rejected(portal,
                    () -> portal.createStatement().executeQuery("select count(*) from collections_dunning_rule_exemption"));
            assertThat(readExemptions.getSQLState()).isEqualTo("42501");
            portal.rollback();
        }
    }
}
