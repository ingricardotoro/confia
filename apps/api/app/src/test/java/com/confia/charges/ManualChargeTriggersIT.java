package com.confia.charges;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.charges.application.ManualChargeView;
import com.confia.charges.application.RequestManualCharge;
import com.confia.charges.infrastructure.JooqManualChargeRepository;
import com.confia.kernel.InstitutionId;
import com.confia.ledger.application.api.LedgerPostingApi;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.AuthenticationMethod;
import com.confia.support.StaffRoleFixtures;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;

/**
 * What the DATABASE refuses about the manual charges, to the owner of the schema and whatever the application does
 * (docs/cortes/charges-manual-charges.md): the second person, the author of a decision, the 72 hours, a decision that names the wrong
 * charge, a MANUAL charge nobody approved, and every update, delete and truncate. The use cases are not exercised here: the rows are
 * written by hand on purpose, the way a defect or an attacker with the credentials of the application would.
 */
class ManualChargeTriggersIT extends ChargesLedgerFixture {

    private static final String HASH = "a".repeat(64);
    private static final String LONG_REASON = "Reposicion de carne de estudiante";

    private interface Statement {

        void run(Connection connection) throws SQLException;
    }

    /** Runs the statement as the owner with the actor of the session set; answers what the database refused with, or null. */
    private static PSQLException refusedAs(UUID institution, UUID sessionActor, Statement statement) throws SQLException {
        try (Connection c = StaffRoleFixtures.ownerTransaction(institution)) {
            if (sessionActor != null) {
                try (PreparedStatement s = c.prepareStatement("select set_config('app.actor_id', ?, true)")) {
                    s.setString(1, sessionActor.toString());
                    s.execute();
                }
            }
            try {
                statement.run(c);
                c.commit();
                return null;
            } catch (PSQLException refused) {
                return refused;
            }
        }
    }

    private static String constraintOf(PSQLException refused) {
        return refused.getServerErrorMessage() == null ? null : refused.getServerErrorMessage().getConstraint();
    }

    private ManualChargeView request(Env env, UUID student) {
        return requestManualCharge(CLOCK).request(env.actor(), UUID.randomUUID().toString(), "request-" + UUID.randomUUID(),
                new RequestManualCharge.Command(student, env.concept(), FEBRUARY, "500.00", "HNL",
                        LocalDate.parse("2027-02-15"), LONG_REASON));
    }

    private static void insertDecision(Connection c, Env env, UUID request, String decision, String reason, UUID charge,
            UUID decidedBy, Instant decidedAt) throws SQLException {
        exec(c, "insert into charges_manual_charge_decision (institution_id, id, request_id, decision, reason, charge_id, "
                + "decided_by, decided_at, request_key, request_hash) values (?, ?, ?, ?, ?, ?, ?, ?::timestamptz, ?, ?)",
                env.institution(), UUID.randomUUID(), request, decision, reason, charge, decidedBy, decidedAt.toString(),
                "key-" + UUID.randomUUID(), HASH);
    }

    private static Instant requestedAt(Env env, UUID request) throws SQLException {
        try (Connection c = StaffRoleFixtures.ownerTransaction(env.institution());
                PreparedStatement s = c.prepareStatement("select requested_at from charges_manual_charge_request "
                        + "where institution_id = ? and id = ?")) {
            s.setObject(1, env.institution());
            s.setObject(2, request);
            try (var rs = s.executeQuery()) {
                rs.next();
                return rs.getTimestamp(1).toInstant();
            }
        }
    }

    @Test
    void theOneWhoRequestedCannotDecideEvenWithTheDatabaseOpenToHim() throws SQLException {
        Env env = seed(1);
        ManualChargeView pending = request(env, env.students().get(0));
        Instant requested = requestedAt(env, pending.id());

        PSQLException refused = refusedAs(env.institution(), env.admin(), c -> insertDecision(c, env, pending.id(),
                "REJECTED", "No corresponde cobrar este carne", null, env.admin(), requested.plusSeconds(60)));

        assertThat((Object) refused).isNotNull();
        assertThat(refused.getSQLState()).isEqualTo("23514");
        assertThat(constraintOf(refused)).isEqualTo("charges_manual_charge_decision_self_chk");
        assertThat(scalar(env.institution(), "select count(*) from charges_manual_charge_decision where institution_id = ?",
                env.institution())).isZero();
    }

    @Test
    void aDecisionIsWrittenByItsAuthorTheAccountOfTheSession() throws SQLException {
        Env env = seed(1);
        ManualChargeView pending = request(env, env.students().get(0));
        Instant requested = requestedAt(env, pending.id());
        UUID approver = UUID.randomUUID();
        UUID someoneElse = UUID.randomUUID();

        PSQLException liar = refusedAs(env.institution(), approver, c -> insertDecision(c, env, pending.id(), "REJECTED",
                "No corresponde cobrar este carne", null, someoneElse, requested.plusSeconds(60)));
        PSQLException anonymous = refusedAs(env.institution(), null, c -> insertDecision(c, env, pending.id(), "REJECTED",
                "No corresponde cobrar este carne", null, approver, requested.plusSeconds(60)));
        PSQLException author = refusedAs(env.institution(), approver, c -> insertDecision(c, env, pending.id(), "REJECTED",
                "No corresponde cobrar este carne", null, approver, requested.plusSeconds(60)));

        assertThat((Object) liar).isNotNull();
        assertThat(liar.getSQLState()).isEqualTo("23514");
        assertThat((Object) anonymous).isNotNull();
        assertThat(anonymous.getSQLState()).isEqualTo("23514");
        assertThat((Object) author).as("the same rejection by its author is accepted").isNull();
    }

    @Test
    void aRequestIsWrittenByItsAuthorToo() throws SQLException {
        Env env = seed(1);
        ManualChargeView pending = request(env, env.students().get(0));

        PSQLException refused = refusedAs(env.institution(), UUID.randomUUID(), c -> exec(c,
                "insert into charges_manual_charge_request (institution_id, id, student_id, payment_concept_id, "
                        + "concept_category, period_start, period_end, period_label, due_on, base_amount, base_currency, "
                        + "tax_amount, tax_currency, total_amount, total_currency, is_taxable, reason, requested_by, "
                        + "request_key, request_hash) values (?, ?, ?, ?, 'TUITION', date '2027-02-01', date '2027-02-28', "
                        + "'2027-02', date '2027-02-15', 10, 'HNL', 0, 'HNL', 10, 'HNL', false, ?, ?, 'k', ?)",
                env.institution(), UUID.randomUUID(), env.students().get(0), env.concept(), LONG_REASON, env.admin(), HASH));

        assertThat(pending).isNotNull();
        assertThat((Object) refused).isNotNull();
        assertThat(refused.getSQLState()).isEqualTo("23514");
    }

    @Test
    void aDecisionComesWithinSeventyTwoHoursOfTheRequestAndNeverBeforeIt() throws SQLException {
        Env env = seed(1);
        ManualChargeView pending = request(env, env.students().get(0));
        Instant requested = requestedAt(env, pending.id());
        UUID approver = UUID.randomUUID();

        PSQLException late = refusedAs(env.institution(), approver, c -> insertDecision(c, env, pending.id(), "REJECTED",
                "No corresponde cobrar este carne", null, approver, requested.plusSeconds(72 * 3600 + 60)));
        PSQLException early = refusedAs(env.institution(), approver, c -> insertDecision(c, env, pending.id(), "REJECTED",
                "No corresponde cobrar este carne", null, approver, requested.minusSeconds(1)));

        assertThat((Object) late).isNotNull();
        assertThat(constraintOf(late)).isEqualTo("charges_manual_charge_decision_window_chk");
        assertThat((Object) early).isNotNull();
        assertThat(constraintOf(early)).isEqualTo("charges_manual_charge_decision_window_chk");
        assertThat(scalar(env.institution(), "select count(*) from charges_manual_charge_decision where institution_id = ?",
                env.institution())).isZero();
    }

    @Test
    void aRequestIsDecidedOnceAndARejectionNeedsItsReasonAndAnApprovalItsCharge() throws SQLException {
        Env env = seed(1);
        ManualChargeView pending = request(env, env.students().get(0));
        Instant requested = requestedAt(env, pending.id());
        UUID approver = UUID.randomUUID();

        PSQLException shortReason = refusedAs(env.institution(), approver, c -> insertDecision(c, env, pending.id(),
                "REJECTED", "corto", null, approver, requested.plusSeconds(60)));
        PSQLException noReason = refusedAs(env.institution(), approver, c -> insertDecision(c, env, pending.id(), "REJECTED",
                null, null, approver, requested.plusSeconds(60)));
        PSQLException approvalWithoutCharge = refusedAs(env.institution(), approver, c -> insertDecision(c, env,
                pending.id(), "APPROVED", null, null, approver, requested.plusSeconds(60)));
        PSQLException first = refusedAs(env.institution(), approver, c -> insertDecision(c, env, pending.id(), "REJECTED",
                "No corresponde cobrar este carne", null, approver, requested.plusSeconds(60)));
        UUID another = UUID.randomUUID();
        PSQLException second = refusedAs(env.institution(), another, c -> insertDecision(c, env, pending.id(), "REJECTED",
                "Tampoco corresponde cobrar este carne", null, another, requested.plusSeconds(120)));

        assertThat(constraintOf(shortReason)).isEqualTo("charges_manual_charge_decision_shape_chk");
        assertThat(constraintOf(noReason)).isEqualTo("charges_manual_charge_decision_shape_chk");
        // The trigger that checks the charge runs before the CHECK of the shape: an approval without a charge names no charge at all.
        assertThat(constraintOf(approvalWithoutCharge)).isEqualTo("charges_manual_charge_decision_charge_chk");
        assertThat((Object) first).isNull();
        assertThat((Object) second).isNotNull();
        assertThat(second.getSQLState()).isEqualTo("23505");
        assertThat(constraintOf(second)).isEqualTo("charges_manual_charge_decision_request_uq");
    }

    @Test
    void anApprovalNeverNamesAChargeThatIsNotTheMANUALChargeTheRequestAsked() throws SQLException {
        Env env = seed(1);
        accrueFebruary(env, "accrual-1");
        UUID automatic = chargesByStudent(env).get(env.students().get(0));
        ManualChargeView pending = request(env, env.students().get(0));
        Instant requested = requestedAt(env, pending.id());
        UUID approver = UUID.randomUUID();

        PSQLException anAutomaticCharge = refusedAs(env.institution(), approver, c -> insertDecision(c, env, pending.id(),
                "APPROVED", null, automatic, approver, requested.plusSeconds(60)));
        PSQLException aCharge = refusedAs(env.institution(), approver, c -> insertDecision(c, env, pending.id(), "APPROVED",
                null, UUID.randomUUID(), approver, requested.plusSeconds(60)));

        assertThat((Object) anAutomaticCharge).isNotNull();
        assertThat(constraintOf(anAutomaticCharge)).isEqualTo("charges_manual_charge_decision_charge_chk");
        assertThat((Object) aCharge).isNotNull();
        assertThat(constraintOf(aCharge)).isEqualTo("charges_manual_charge_decision_charge_chk");
    }

    @Test
    void aMANUALChargeNobodyApprovedCannotCommit() throws SQLException {
        Env env = seed(1);
        UUID student = env.students().get(0);
        ManualChargeView pending = request(env, student);
        JooqManualChargeRepository repository = new JooqManualChargeRepository(dsl);
        InstitutionId institution = new InstitutionId(env.institution());
        AuthenticatedActor actor = new AuthenticatedActor(UUID.randomUUID(), env.institution(), UUID.randomUUID(),
                UUID.randomUUID(), Set.of(AuthenticationMethod.PASSWORD), CLOCK.instant(), CLOCK.instant().plusSeconds(900));
        UUID chargeId = UUID.randomUUID();

        assertThatThrownBy(() -> transactionRunner().execute(actor.securityContext(UUID.randomUUID().toString()), () -> {
            var request = repository.findRequest(institution, pending.id()).orElseThrow();
            LedgerPostingApi.Actor ledgerActor = new LedgerPostingApi.Actor(env.institution(), actor.accountId(), "staff",
                    UUID.randomUUID());
            UUID transaction = ledger().postCharge(ledgerActor, new LedgerPostingApi.ChargePosting(FEBRUARY, "charges",
                    chargeId, "charges:manual:" + chargeId, List.of(
                            new LedgerPostingApi.Line(env.receivable(), student, LedgerPostingApi.Side.DEBIT,
                                    request.amounts().total()),
                            new LedgerPostingApi.Line(env.revenue(), null, LedgerPostingApi.Side.CREDIT,
                                    request.amounts().base()),
                            new LedgerPostingApi.Line(env.taxAccount(), null, LedgerPostingApi.Side.CREDIT,
                                    request.amounts().tax())))).transactionId();
            repository.insertCharge(institution, chargeId, request, transaction, actor.accountId());
            return null;
        })).hasStackTraceContaining("a manual charge is the result of an approved request");

        assertThat(scalar(env.institution(), "select count(*) from charges_charge where institution_id = ?",
                env.institution())).isZero();
        assertThat(scalar(env.institution(), "select count(*) from ledger_transaction where institution_id = ?",
                env.institution())).isZero();
    }

    @Test
    void nothingIsUpdatedDeletedOrTruncatedByAnyone() throws SQLException {
        Env env = seed(1);
        ManualChargeView pending = request(env, env.students().get(0));
        Instant requested = requestedAt(env, pending.id());
        UUID approver = UUID.randomUUID();
        PSQLException decided = refusedAs(env.institution(), approver, c -> insertDecision(c, env, pending.id(), "REJECTED",
                "No corresponde cobrar este carne", null, approver, requested.plusSeconds(60)));
        assertThat((Object) decided).isNull();

        for (String statement : List.of(
                "update charges_manual_charge_request set reason = 'otro motivo que tambien es largo' where institution_id = ?",
                "update charges_manual_charge_request set base_amount = 1 where institution_id = ?",
                "delete from charges_manual_charge_request where institution_id = ?",
                "update charges_manual_charge_decision set decision = 'APPROVED' where institution_id = ?",
                "delete from charges_manual_charge_decision where institution_id = ?")) {
            PSQLException refused = refusedAs(env.institution(), approver, c -> exec(c, statement, env.institution()));
            assertThat((Object) refused).as(statement).isNotNull();
            assertThat(refused.getSQLState()).as(statement).isEqualTo("23001");
        }
        for (String table : List.of("charges_manual_charge_request", "charges_manual_charge_decision")) {
            PSQLException refused = refusedAs(env.institution(), approver, c -> exec(c, "truncate table " + table + " cascade"));
            assertThat((Object) refused).as(table).isNotNull();
            assertThat(refused.getSQLState()).isEqualTo("23001");
        }
        assertThat(scalar(env.institution(), "select count(*) from charges_manual_charge_request where institution_id = ?",
                env.institution())).isEqualTo(1);
    }

    @Test
    void theApplicationRoleHasNoPrivilegeToUpdateOrDeleteEither() throws SQLException {
        Env env = seed(1);
        request(env, env.students().get(0));

        for (String statement : List.of("update charges_manual_charge_request set reason = reason",
                "delete from charges_manual_charge_request", "update charges_manual_charge_decision set reason = reason",
                "delete from charges_manual_charge_decision")) {
            try (Connection c = com.confia.support.SharedPostgresContainer.connectionAs("confia_admin_app")) {
                c.setAutoCommit(false);
                try (PreparedStatement context = c.prepareStatement("select set_config('app.institution_id', ?, true)")) {
                    context.setString(1, env.institution().toString());
                    context.execute();
                }
                assertThatThrownBy(() -> {
                    try (PreparedStatement s = c.prepareStatement(statement)) {
                        s.executeUpdate();
                    }
                }).as(statement).isInstanceOf(PSQLException.class).extracting(e -> ((PSQLException) e).getSQLState())
                        .isEqualTo("42501");
            }
        }
    }
}
