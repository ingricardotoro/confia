package com.confia.charges;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.charges.application.AdjustmentView;
import com.confia.charges.application.RequestAdjustment;
import com.confia.kernel.CurrencyCode;
import com.confia.kernel.Money;
import com.confia.ledger.application.api.LedgerPostingApi;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.AuthenticationMethod;
import com.confia.support.StaffRoleFixtures;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;

/**
 * What the DATABASE refuses about the adjustments, to the owner of the schema and whatever the application does
 * (docs/cortes/charges-adjustments.md): the second person, the author of a decision, the 72 hours, a decision that names the wrong
 * ledger transaction, an ADJUSTMENT of the charges that nobody approved, the charge a request may name, and every update, delete and
 * truncate. The use cases are not exercised for the refusals: the rows are written by hand on purpose, the way a defect or an attacker
 * with the credentials of the application would.
 */
class AdjustmentTriggersIT extends ChargesLedgerFixture {

    private static final String HASH = "a".repeat(64);
    private static final String WHY = "Cobro de mas por error de captura";
    private static final String NO = "El cobro era correcto segun el contrato";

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

    private Env seedWithCharge() throws SQLException {
        Env env = seed(1, "1363.64", "10", "HNL");
        addAdjustmentsAccount(env, "INCOME");
        accrueFebruary(env, "accrual-1");
        return env;
    }

    private UUID chargeOf(Env env) throws SQLException {
        return chargesByStudent(env).get(env.students().get(0));
    }

    private AdjustmentView request(Env env, UUID charge) {
        return requestAdjustment(CLOCK).request(env.actor(), UUID.randomUUID().toString(), "request-" + UUID.randomUUID(),
                new RequestAdjustment.Command(charge, "100.00", "HNL", WHY));
    }

    private static void insertDecision(Connection c, Env env, UUID request, String decision, String reason, UUID transaction,
            UUID decidedBy, Instant decidedAt) throws SQLException {
        exec(c, "insert into charges_adjustment_decision (institution_id, id, request_id, decision, reason, "
                + "ledger_transaction_id, decided_by, decided_at, request_key, request_hash) "
                + "values (?, ?, ?, ?, ?, ?, ?, ?::timestamptz, ?, ?)", env.institution(), UUID.randomUUID(), request, decision,
                reason, transaction, decidedBy, decidedAt.toString(), "key-" + UUID.randomUUID(), HASH);
    }

    private static Instant requestedAt(Env env, UUID request) throws SQLException {
        try (Connection c = StaffRoleFixtures.ownerTransaction(env.institution());
                PreparedStatement s = c.prepareStatement("select requested_at from charges_adjustment_request "
                        + "where institution_id = ? and id = ?")) {
            s.setObject(1, env.institution());
            s.setObject(2, request);
            try (var rs = s.executeQuery()) {
                rs.next();
                return rs.getTimestamp(1).toInstant();
            }
        }
    }

    private static void insertRequest(Connection c, Env env, UUID charge, UUID student, String amount, String currency,
            UUID requestedBy) throws SQLException {
        exec(c, "insert into charges_adjustment_request (institution_id, id, charge_id, student_id, amount, currency, reason, "
                + "requested_by, request_key, request_hash) values (?, ?, ?, ?, ?::numeric, ?, ?, ?, ?, ?)", env.institution(),
                UUID.randomUUID(), charge, student, amount, currency, WHY, requestedBy, "key-" + UUID.randomUUID(), HASH);
    }

    @Test
    void theOneWhoRequestedCannotDecideEvenWithTheDatabaseOpenToHim() throws SQLException {
        Env env = seedWithCharge();
        AdjustmentView pending = request(env, chargeOf(env));
        Instant requested = requestedAt(env, pending.id());

        PSQLException refused = refusedAs(env.institution(), env.admin(), c -> insertDecision(c, env, pending.id(), "REJECTED",
                NO, null, env.admin(), requested.plusSeconds(60)));

        assertThat((Object) refused).isNotNull();
        assertThat(refused.getSQLState()).isEqualTo("23514");
        assertThat(constraintOf(refused)).isEqualTo("charges_adjustment_decision_self_chk");
        assertThat(scalar(env.institution(), "select count(*) from charges_adjustment_decision where institution_id = ?",
                env.institution())).isZero();
    }

    @Test
    void aDecisionIsWrittenByItsAuthorTheAccountOfTheSession() throws SQLException {
        Env env = seedWithCharge();
        AdjustmentView pending = request(env, chargeOf(env));
        Instant requested = requestedAt(env, pending.id());
        UUID approver = UUID.randomUUID();

        PSQLException liar = refusedAs(env.institution(), approver, c -> insertDecision(c, env, pending.id(), "REJECTED", NO,
                null, UUID.randomUUID(), requested.plusSeconds(60)));
        PSQLException anonymous = refusedAs(env.institution(), null, c -> insertDecision(c, env, pending.id(), "REJECTED", NO,
                null, approver, requested.plusSeconds(60)));
        PSQLException author = refusedAs(env.institution(), approver, c -> insertDecision(c, env, pending.id(), "REJECTED", NO,
                null, approver, requested.plusSeconds(60)));

        assertThat((Object) liar).isNotNull();
        assertThat(liar.getSQLState()).isEqualTo("23514");
        assertThat((Object) anonymous).isNotNull();
        assertThat(anonymous.getSQLState()).isEqualTo("23514");
        assertThat((Object) author).as("the same rejection by its author is accepted").isNull();
    }

    @Test
    void aDecisionComesWithinSeventyTwoHoursOfTheRequestAndNeverBeforeIt() throws SQLException {
        Env env = seedWithCharge();
        AdjustmentView pending = request(env, chargeOf(env));
        Instant requested = requestedAt(env, pending.id());
        UUID approver = UUID.randomUUID();

        PSQLException late = refusedAs(env.institution(), approver, c -> insertDecision(c, env, pending.id(), "REJECTED", NO,
                null, approver, requested.plusSeconds(72 * 3600 + 60)));
        PSQLException early = refusedAs(env.institution(), approver, c -> insertDecision(c, env, pending.id(), "REJECTED", NO,
                null, approver, requested.minusSeconds(1)));

        assertThat(constraintOf(late)).isEqualTo("charges_adjustment_decision_window_chk");
        assertThat(constraintOf(early)).isEqualTo("charges_adjustment_decision_window_chk");
        assertThat(scalar(env.institution(), "select count(*) from charges_adjustment_decision where institution_id = ?",
                env.institution())).isZero();
    }

    @Test
    void aRequestIsDecidedOnceAndARejectionNeedsItsReasonAndAnApprovalItsTransaction() throws SQLException {
        Env env = seedWithCharge();
        AdjustmentView pending = request(env, chargeOf(env));
        Instant requested = requestedAt(env, pending.id());
        UUID approver = UUID.randomUUID();

        PSQLException shortReason = refusedAs(env.institution(), approver, c -> insertDecision(c, env, pending.id(), "REJECTED",
                "corto", null, approver, requested.plusSeconds(60)));
        PSQLException noReason = refusedAs(env.institution(), approver, c -> insertDecision(c, env, pending.id(), "REJECTED",
                null, null, approver, requested.plusSeconds(60)));
        PSQLException approvalWithoutTransaction = refusedAs(env.institution(), approver, c -> insertDecision(c, env,
                pending.id(), "APPROVED", null, null, approver, requested.plusSeconds(60)));
        PSQLException first = refusedAs(env.institution(), approver, c -> insertDecision(c, env, pending.id(), "REJECTED", NO,
                null, approver, requested.plusSeconds(60)));
        UUID another = UUID.randomUUID();
        PSQLException second = refusedAs(env.institution(), another, c -> insertDecision(c, env, pending.id(), "REJECTED", NO,
                null, another, requested.plusSeconds(120)));

        assertThat(constraintOf(shortReason)).isEqualTo("charges_adjustment_decision_shape_chk");
        assertThat(constraintOf(noReason)).isEqualTo("charges_adjustment_decision_shape_chk");
        // The trigger runs before the CHECK of the shape: an approval without a transaction names no transaction at all.
        assertThat(constraintOf(approvalWithoutTransaction)).isEqualTo("charges_adjustment_decision_posting_chk");
        assertThat((Object) first).isNull();
        assertThat((Object) second).isNotNull();
        assertThat(second.getSQLState()).isEqualTo("23505");
        assertThat(constraintOf(second)).isEqualTo("charges_adjustment_decision_request_uq");
    }

    @Test
    void anApprovalNeverNamesATransactionThatIsNotTheAdjustmentThisTransactionPostedForTheRequest() throws SQLException {
        Env env = seedWithCharge();
        UUID charge = chargeOf(env);
        AdjustmentView pending = request(env, charge);
        Instant requested = requestedAt(env, pending.id());
        UUID chargeTransaction = firstId(env.institution(),
                "select ledger_transaction_id from charges_charge where institution_id = ? and id = ?", env.institution(), charge);
        UUID approver = UUID.randomUUID();

        PSQLException theChargeTransaction = refusedAs(env.institution(), approver, c -> insertDecision(c, env, pending.id(),
                "APPROVED", null, chargeTransaction, approver, requested.plusSeconds(60)));
        PSQLException unknown = refusedAs(env.institution(), approver, c -> insertDecision(c, env, pending.id(), "APPROVED",
                null, UUID.randomUUID(), approver, requested.plusSeconds(60)));

        assertThat((Object) theChargeTransaction).isNotNull();
        assertThat(constraintOf(theChargeTransaction)).isEqualTo("charges_adjustment_decision_posting_chk");
        assertThat((Object) unknown).isNotNull();
        assertThat(constraintOf(unknown)).isEqualTo("charges_adjustment_decision_posting_chk");
    }

    @Test
    void anAdjustmentOfTheChargesNobodyApprovedCannotCommit() throws SQLException {
        Env env = seedWithCharge();
        UUID student = env.students().get(0);
        UUID adjustments = firstId(env.institution(),
                "select ledger_account_id from charges_posting_account where institution_id = ? and purpose = 'ADJUSTMENTS'",
                env.institution());
        AuthenticatedActor actor = new AuthenticatedActor(UUID.randomUUID(), env.institution(), UUID.randomUUID(),
                UUID.randomUUID(), Set.of(AuthenticationMethod.PASSWORD), CLOCK.instant(), CLOCK.instant().plusSeconds(900));
        UUID source = UUID.randomUUID();
        Money hundred = Money.of("100.00", CurrencyCode.HNL);

        assertThatThrownBy(() -> transactionRunner().execute(actor.securityContext(UUID.randomUUID().toString()), () -> {
            LedgerPostingApi.Actor ledgerActor = new LedgerPostingApi.Actor(env.institution(), actor.accountId(), "staff",
                    UUID.randomUUID());
            return ledger().postAdjustment(ledgerActor, new LedgerPostingApi.AdjustmentPosting(FEBRUARY, "charges", source, WHY,
                    "charges:adjustment:" + source, List.of(
                            new LedgerPostingApi.Line(adjustments, null, LedgerPostingApi.Side.DEBIT, hundred),
                            new LedgerPostingApi.Line(env.receivable(), student, LedgerPostingApi.Side.CREDIT, hundred))));
        })).hasStackTraceContaining("an adjustment of the charges is the result of an approved request");

        assertThat(scalar(env.institution(), "select count(*) from ledger_transaction where institution_id = ? "
                + "and kind = 'ADJUSTMENT'", env.institution())).isZero();
    }

    @Test
    void aRequestNamesAnActiveChargeOfTheStudentInItsCurrencyUpToItsTotalAndIsWrittenByItsAuthor() throws SQLException {
        Env env = seed(2, "1363.64", "10", "HNL");
        accrueFebruary(env, "accrual-1");
        UUID charge = chargesByStudent(env).get(env.students().get(0));
        UUID student = env.students().get(0);
        UUID anotherStudent = env.students().get(1);
        UUID author = UUID.randomUUID();

        PSQLException good = refusedAs(env.institution(), author, c -> insertRequest(c, env, charge, student, "100.00", "HNL",
                author));
        PSQLException notTheAuthor = refusedAs(env.institution(), author, c -> insertRequest(c, env, charge, student, "100.00",
                "HNL", UUID.randomUUID()));
        PSQLException anonymous = refusedAs(env.institution(), null, c -> insertRequest(c, env, charge, student, "100.00", "HNL",
                author));
        PSQLException otherStudent = refusedAs(env.institution(), author, c -> insertRequest(c, env, charge, anotherStudent,
                "100.00", "HNL", author));
        PSQLException otherCurrency = refusedAs(env.institution(), author, c -> insertRequest(c, env, charge, student, "100.00",
                "USD", author));
        PSQLException aboveTheTotal = refusedAs(env.institution(), author, c -> insertRequest(c, env, charge, student,
                "1500.01", "HNL", author));
        PSQLException zero = refusedAs(env.institution(), author, c -> insertRequest(c, env, charge, student, "0.00", "HNL",
                author));
        PSQLException thirdDecimal = refusedAs(env.institution(), author, c -> insertRequest(c, env, charge, student, "1.005",
                "HNL", author));

        assertThat((Object) good).isNull();
        assertThat(notTheAuthor.getSQLState()).isEqualTo("23514");
        assertThat(anonymous.getSQLState()).isEqualTo("23514");
        assertThat(constraintOf(otherStudent)).isEqualTo("charges_adjustment_request_charge_chk");
        assertThat(constraintOf(otherCurrency)).isEqualTo("charges_adjustment_request_charge_chk");
        assertThat(constraintOf(aboveTheTotal)).isEqualTo("charges_adjustment_request_charge_chk");
        assertThat(constraintOf(zero)).isEqualTo("charges_adjustment_request_amount_chk");
        assertThat(constraintOf(thirdDecimal)).isEqualTo("charges_adjustment_request_amount_chk");
    }

    @Test
    void aRequestOnAVoidedChargeIsRefused() throws SQLException {
        Env env = seedWithCharge();
        UUID charge = chargeOf(env);
        voidCharge().voidCharge(env.actor(), UUID.randomUUID().toString(), "void-1", charge, REASON);
        UUID author = UUID.randomUUID();

        PSQLException refused = refusedAs(env.institution(), author, c -> insertRequest(c, env, charge, env.students().get(0),
                "100.00", "HNL", author));

        assertThat((Object) refused).isNotNull();
        assertThat(constraintOf(refused)).isEqualTo("charges_adjustment_request_voided_chk");
    }

    @Test
    void nothingIsUpdatedDeletedOrTruncatedByAnyone() throws SQLException {
        Env env = seedWithCharge();
        AdjustmentView pending = request(env, chargeOf(env));
        Instant requested = requestedAt(env, pending.id());
        UUID approver = UUID.randomUUID();
        PSQLException decided = refusedAs(env.institution(), approver, c -> insertDecision(c, env, pending.id(), "REJECTED", NO,
                null, approver, requested.plusSeconds(60)));
        assertThat((Object) decided).isNull();

        for (String statement : List.of(
                "update charges_adjustment_request set reason = 'otro motivo que tambien es largo' where institution_id = ?",
                "update charges_adjustment_request set amount = 1 where institution_id = ?",
                "delete from charges_adjustment_request where institution_id = ?",
                "update charges_adjustment_decision set decision = 'APPROVED' where institution_id = ?",
                "delete from charges_adjustment_decision where institution_id = ?")) {
            PSQLException refused = refusedAs(env.institution(), approver, c -> exec(c, statement, env.institution()));
            assertThat((Object) refused).as(statement).isNotNull();
            assertThat(refused.getSQLState()).as(statement).isEqualTo("23001");
        }
        for (String table : List.of("charges_adjustment_request", "charges_adjustment_decision")) {
            PSQLException refused = refusedAs(env.institution(), approver, c -> exec(c, "truncate table " + table + " cascade"));
            assertThat((Object) refused).as(table).isNotNull();
            assertThat(refused.getSQLState()).isEqualTo("23001");
        }
        assertThat(scalar(env.institution(), "select count(*) from charges_adjustment_request where institution_id = ?",
                env.institution())).isEqualTo(1);
    }

    @Test
    void theApplicationRoleHasNoPrivilegeToUpdateOrDeleteEither() throws SQLException {
        Env env = seedWithCharge();
        request(env, chargeOf(env));

        for (String statement : List.of("update charges_adjustment_request set reason = reason",
                "delete from charges_adjustment_request", "update charges_adjustment_decision set reason = reason",
                "delete from charges_adjustment_decision")) {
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
