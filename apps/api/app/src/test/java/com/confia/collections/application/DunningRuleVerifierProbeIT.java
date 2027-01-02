package com.confia.collections.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.collections.application.ManageDunningRules.MoneyText;
import com.confia.collections.domain.DunningRuleSelfActivationException;
import com.confia.collections.domain.DunningRuleStartNotAfterActiveException;
import com.confia.collections.domain.InvalidDunningRuleStateException;
import com.confia.collections.domain.InvalidDunningRuleValueException;
import com.confia.collections.domain.ResourceNotFoundException;
import com.confia.collections.infrastructure.JooqDunningRuleRepository;
import com.confia.collections.infrastructure.PaymentsStudentBalanceReader;
import com.confia.collections.infrastructure.ScholarshipsExemptionReader;
import com.confia.payments.PaymentsFixture;
import com.confia.payments.application.StudentOutstandingCharges;
import com.confia.payments.infrastructure.JooqPaymentAllocationRepository;
import com.confia.scholarships.infrastructure.JooqScholarshipExemptions;
import com.confia.shared.infrastructure.JooqAuditLogWriter;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.students.infrastructure.JooqStudentDirectory;
import com.confia.support.StaffRoleFixtures;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Independent verifier probes (odd/tasks/collections-dunning-rules.md, S5, S6, S7, A1, A2): a refused command leaves the rows of
 * the rules and the audit log byte for byte as they were, and a simulation changes no row of any financial table. People and amounts
 * are fictional.
 */
class DunningRuleVerifierProbeIT extends PaymentsFixture {

    private static final Instant AT = Instant.parse("2027-02-20T18:00:00Z");
    private static final Clock FIXED = Clock.fixed(AT, ZoneOffset.UTC);
    private static final LocalDate TODAY = LocalDate.of(2027, 2, 20);

    private ScholarshipsExemptionReader exemptions() {
        return new ScholarshipsExemptionReader(new JooqScholarshipExemptions(dsl));
    }

    private ManageDunningRules manage() {
        return new ManageDunningRules(transactionRunner(), new JooqDunningRuleRepository(dsl), exemptions(),
                new JooqAuditLogWriter(dsl), FIXED);
    }

    private SimulateLateFees simulate() {
        return new SimulateLateFees(transactionRunner(), new JooqDunningRuleRepository(dsl), new JooqStudentDirectory(dsl),
                new PaymentsStudentBalanceReader(new StudentOutstandingCharges(payable(), new JooqPaymentAllocationRepository(dsl))),
                exemptions(), new JooqAuditLogWriter(dsl), FIXED);
    }

    /** A digest of every row of a table of the institution, in a stable order. */
    private static String digest(UUID institution, String table, String order) throws SQLException {
        try (Connection c = StaffRoleFixtures.ownerTransaction(institution);
                PreparedStatement s = c.prepareStatement("select coalesce(md5(string_agg(t::text, '|' order by " + order
                        + ")), 'empty') from " + table + " t where institution_id = ?")) {
            s.setObject(1, institution);
            try (ResultSet rs = s.executeQuery()) {
                rs.next();
                return rs.getString(1);
            }
        }
    }

    private static String state(UUID institution) throws SQLException {
        return digest(institution, "collections_dunning_rule", "id") + "/"
                + digest(institution, "collections_dunning_rule_exemption", "rule_id, scholarship_id") + "/"
                + digest(institution, "shared_audit_log", "id");
    }

    @Test
    void everyRefusedCommandLeavesTheRulesAndTheAuditLogUnchanged() throws SQLException {
        Pay pay = seedPayments(1, "800.00", "10");
        UUID institution = pay.institution();
        AuthenticatedActor registrant = actorOf(institution, "administrator");
        AuthenticatedActor approver = actorOf(institution, "super_admin");
        DunningRuleView inForce = manage().register(registrant, request(), 5, "fixed", new MoneyText("50.00", "HNL"), null,
                new MoneyText("100.00", "HNL"), List.of(), TODAY);
        manage().activate(approver, request(), inForce.id());
        DunningRuleView sameStart = manage().register(registrant, request(), 3, "percentage", null, "5",
                new MoneyText("80.00", "HNL"), List.of(), TODAY);
        DunningRuleView own = manage().register(approver, request(), 1, "fixed", new MoneyText("10.00", "HNL"), null,
                new MoneyText("20.00", "HNL"), List.of(), TODAY.plusDays(3));
        String before = state(institution);

        assertThatThrownBy(() -> manage().activate(approver, request(), sameStart.id()))
                .isInstanceOf(DunningRuleStartNotAfterActiveException.class);
        assertThatThrownBy(() -> manage().activate(approver, request(), own.id()))
                .isInstanceOf(DunningRuleSelfActivationException.class);
        assertThatThrownBy(() -> manage().discard(registrant, request(), inForce.id()))
                .isInstanceOf(InvalidDunningRuleStateException.class);
        assertThatThrownBy(() -> manage().activate(approver, request(), inForce.id()))
                .isInstanceOf(InvalidDunningRuleStateException.class);
        assertThatThrownBy(() -> manage().activate(approver, request(), UUID.randomUUID()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> manage().register(registrant, request(), 1, "fixed", new MoneyText("10.00", "USD"), null,
                new MoneyText("20.00", "HNL"), List.of(), TODAY)).isInstanceOf(InvalidDunningRuleValueException.class);
        assertThatThrownBy(() -> manage().register(registrant, request(), 1, "fixed", new MoneyText("10.00", "HNL"), null,
                new MoneyText("20.00", "HNL"), List.of(UUID.randomUUID()), TODAY))
                .isInstanceOf(InvalidDunningRuleValueException.class);
        assertThatThrownBy(() -> manage().register(registrant, request(), 1, "fixed", new MoneyText("10.00", "HNL"), null,
                new MoneyText("20.00", "HNL"), List.of(), TODAY.minusDays(1))).isInstanceOf(InvalidDunningRuleValueException.class);

        assertThat(state(institution)).as("the rows of the rules, their exemptions and the audit log").isEqualTo(before);
    }

    @Test
    void anActivationOfAnotherInstitutionsRuleLeavesBothInstitutionsUnchanged() throws SQLException {
        Pay mine = seedPayments(1, "800.00", "10");
        Pay theirs = seedPayments(1, "800.00", "10");
        DunningRuleView rule = manage().register(actorOf(mine.institution(), "administrator"), request(), 5, "fixed",
                new MoneyText("50.00", "HNL"), null, new MoneyText("100.00", "HNL"), List.of(), TODAY);
        AuthenticatedActor stranger = actorOf(theirs.institution(), "super_admin");
        String mineBefore = state(mine.institution());
        String theirsBefore = state(theirs.institution());

        assertThatThrownBy(() -> manage().activate(stranger, request(), rule.id())).isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> manage().discard(actorOf(theirs.institution(), "administrator"), request(), rule.id()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> manage().get(stranger, request(), rule.id())).isInstanceOf(ResourceNotFoundException.class);
        assertThat(manage().list(stranger, request(), 0, 50, null, null).items()).isEmpty();

        assertThat(state(mine.institution())).isEqualTo(mineBefore);
        assertThat(state(theirs.institution())).isEqualTo(theirsBefore);
    }

    @Test
    void aSimulationChangesNoFinancialRowAndOnlyAppendsItsAuditEntry() throws SQLException {
        Pay pay = seedPayments(1, "800.00", "10");
        accrueFebruary(pay.env(), "feb");
        UUID institution = pay.institution();
        DunningRuleView rule = manage().register(actorOf(institution, "administrator"), request(), 0, "percentage", null, "5",
                new MoneyText("1000.00", "HNL"), List.of(), TODAY);
        manage().activate(actorOf(institution, "super_admin"), request(), rule.id());
        AuthenticatedActor reader = actorOf(institution, "cashier");
        String rules = digest(institution, "collections_dunning_rule", "id");
        String charges = digest(institution, "charges_charge", "id");
        String ledger = digest(institution, "ledger_transaction", "id");
        long audit = scalar(institution, "select count(*) from shared_audit_log where institution_id = ?", institution);

        LateFeeSimulationView view = simulate().simulate(reader, request(), pay.student(0), TODAY.plusDays(30), null);

        assertThat(view.totalFee().isPositive()).isTrue();
        assertThat(digest(institution, "collections_dunning_rule", "id")).isEqualTo(rules);
        assertThat(digest(institution, "charges_charge", "id")).isEqualTo(charges);
        assertThat(digest(institution, "ledger_transaction", "id")).isEqualTo(ledger);
        assertThat(scalar(institution, "select count(*) from shared_audit_log where institution_id = ?", institution))
                .isEqualTo(audit + 1);
    }
}
