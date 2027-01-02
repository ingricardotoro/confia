package com.confia.collections.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.catalog.infrastructure.JooqPaymentConceptDirectory;
import com.confia.collections.application.ManageDunningRules.MoneyText;
import com.confia.collections.domain.NoActiveDunningRuleException;
import com.confia.collections.domain.ResourceNotFoundException;
import com.confia.collections.infrastructure.JooqDunningRuleRepository;
import com.confia.collections.infrastructure.PaymentsStudentBalanceReader;
import com.confia.collections.infrastructure.ScholarshipsExemptionReader;
import com.confia.kernel.CurrencyCode;
import com.confia.kernel.Money;
import com.confia.organization.infrastructure.JooqAcademicStructureDirectory;
import com.confia.payments.PaymentsFixture;
import com.confia.payments.application.StudentOutstandingCharges;
import com.confia.payments.infrastructure.JooqPaymentAllocationRepository;
import com.confia.scholarships.application.AwardView;
import com.confia.scholarships.application.DecideAward;
import com.confia.scholarships.application.ManageScholarships;
import com.confia.scholarships.application.RequestAward;
import com.confia.scholarships.application.ScholarshipView;
import com.confia.scholarships.infrastructure.JooqAwardDecisionRepository;
import com.confia.scholarships.infrastructure.JooqAwardRepository;
import com.confia.scholarships.infrastructure.JooqScholarshipExemptions;
import com.confia.scholarships.infrastructure.JooqScholarshipRepository;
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
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The simulation of the late fee against a real PostgreSQL with the real adapters of {@code payments} and {@code scholarships}
 * (docs/cortes/collections-dunning-rules.md, A1): the charges of a seeded student with partial payments, the exempt scholarship, the
 * isolation between institutions, and that a simulation writes no charge, no ledger entry and no payment, only its audit entry. The
 * institution is seeded with a fictional concept of 800.00 and a fictional 10 % tax, so each charge is 880.00 and falls due on the
 * fifth of the month. People, codes and amounts are fictional. The clock is fixed so that the cutoff of the cases does not depend on
 * the day the suite runs.
 */
class SimulateLateFeesIT extends PaymentsFixture {

    private static final Instant AT = Instant.parse("2027-02-20T18:00:00Z");
    private static final Clock FIXED = Clock.fixed(AT, ZoneOffset.UTC);
    private static final LocalDate TODAY = LocalDate.of(2027, 2, 20);
    private static final LocalDate DUE = LocalDate.of(2027, 2, 5);

    private static Money hnl(String amount) {
        return Money.of(amount, CurrencyCode.HNL);
    }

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

    private DunningRuleView activeRule(Pay pay, int grace, String percentage, String cap, List<UUID> exempt) throws SQLException {
        AuthenticatedActor registrant = actorOf(pay.institution(), "administrator");
        AuthenticatedActor approver = actorOf(pay.institution(), "super_admin");
        DunningRuleView pending = manage().register(registrant, request(), grace, "percentage", null, percentage,
                new MoneyText(cap, "HNL"), exempt, TODAY);
        return manage().activate(approver, request(), pending.id());
    }

    private Pay payer() throws SQLException {
        Pay pay = seedPayments(2, "800.00", "10");
        accrueFebruary(pay.env(), "feb");
        return pay;
    }

    private LocalDate dueOf(Pay pay, int student) throws SQLException {
        try (Connection c = StaffRoleFixtures.ownerTransaction(pay.institution());
                PreparedStatement s = c.prepareStatement(
                        "select due_on from charges_charge where institution_id = ? and student_id = ?")) {
            s.setObject(1, pay.institution());
            s.setObject(2, pay.student(student));
            try (ResultSet rs = s.executeQuery()) {
                rs.next();
                return rs.getObject(1, LocalDate.class);
            }
        }
    }

    private long count(Pay pay, String table) throws SQLException {
        return scalar(pay.institution(), "select count(*) from " + table + " where institution_id = ?", pay.institution());
    }

    // --- The breakdown over real charges and payments ---

    @Test
    void aStudentWithAPartialPaymentIsSimulatedOnWhatIsPendingAndNothingIsApplied() throws SQLException {
        Pay pay = payer();
        assertThat(dueOf(pay, 0)).as("the fifth of February, the day the fixture falls due").isEqualTo(DUE);
        registerPayment().register(pay.cashier(), request(), "pay-" + UUID.randomUUID(), cash(pay.student(0), "300.00"));
        DunningRuleView rule = activeRule(pay, 5, "5", "1000.00", List.of());
        AuthenticatedActor reader = actorOf(pay.institution(), "cashier");
        long charges = count(pay, "charges_charge");
        long ledger = count(pay, "ledger_transaction");
        long payments = count(pay, "payments_payment");
        long allocations = count(pay, "payments_payment_allocation");

        LateFeeSimulationView view = simulate().simulate(reader, request(), pay.student(0), null, null);

        assertThat(view.ruleId()).isEqualTo(rule.id());
        assertThat(view.cutoff()).isEqualTo(TODAY);
        assertThat(view.lines()).hasSize(1);
        LateFeeSimulationView.Line line = view.lines().get(0);
        assertThat(line.dueOn()).isEqualTo(DUE);
        assertThat(line.base()).as("880.00 less the 300.00 paid").isEqualTo(hnl("580.00"));
        assertThat(line.daysLate()).isEqualTo(15);
        assertThat(line.graceEndsOn()).isEqualTo(DUE.plusDays(5));
        assertThat(line.status()).isEqualTo("fee");
        assertThat(line.rawFee().toPlainString()).isEqualTo("29.0000");
        assertThat(line.capApplied()).isFalse();
        assertThat(line.fee()).isEqualTo(hnl("29.00"));
        assertThat(view.totalFee()).isEqualTo(hnl("29.00"));
        assertThat(count(pay, "charges_charge")).isEqualTo(charges);
        assertThat(count(pay, "ledger_transaction")).isEqualTo(ledger);
        assertThat(count(pay, "payments_payment")).isEqualTo(payments);
        assertThat(count(pay, "payments_payment_allocation")).isEqualTo(allocations);
        assertThat(scalar(pay.institution(), "select count(*) from shared_audit_log where institution_id = ? "
                + "and action = 'collections.dunning-simulation.run' and entity_id = '" + pay.student(0) + "'", pay.institution()))
                .isEqualTo(1);
    }

    @Test
    void theOtherStudentOwesTheWholeChargeAndTheCapHoldsTheFeeBack() throws SQLException {
        Pay pay = payer();
        registerPayment().register(pay.cashier(), request(), "pay-" + UUID.randomUUID(), cash(pay.student(0), "300.00"));
        activeRule(pay, 5, "10", "50.00", List.of());

        LateFeeSimulationView view = simulate().simulate(actorOf(pay.institution(), "cashier"), request(), pay.student(1), null,
                null);

        LateFeeSimulationView.Line line = view.lines().get(0);
        assertThat(line.base()).isEqualTo(hnl("880.00"));
        assertThat(line.rawFee().toPlainString()).isEqualTo("88.0000");
        assertThat(line.capApplied()).isTrue();
        assertThat(line.fee()).isEqualTo(hnl("50.00"));
    }

    @Test
    void aFullyPaidChargeIsNotListedAndTheLastGraceDayHasNoFeeButTheNextOneDoes() throws SQLException {
        Pay pay = payer();
        registerPayment().register(pay.cashier(), request(), "pay-" + UUID.randomUUID(), cash(pay.student(0), "880.00"));
        activeRule(pay, 15, "5", "1000.00", List.of());
        AuthenticatedActor reader = actorOf(pay.institution(), "cashier");

        assertThat(simulate().simulate(reader, request(), pay.student(0), null, null).lines()).as("nothing pending").isEmpty();
        LateFeeSimulationView lastGraceDay = simulate().simulate(reader, request(), pay.student(1), TODAY, null);
        LateFeeSimulationView nextDay = simulate().simulate(reader, request(), pay.student(1), TODAY.plusDays(1), null);

        assertThat(lastGraceDay.lines().get(0).status()).isEqualTo("in_grace");
        assertThat(lastGraceDay.lines().get(0).daysLate()).isEqualTo(15);
        assertThat(lastGraceDay.totalFee()).isEqualTo(hnl("0"));
        assertThat(nextDay.lines().get(0).status()).isEqualTo("fee");
        assertThat(nextDay.lines().get(0).fee()).isEqualTo(hnl("44.00"));
    }

    // --- The exempt scholarship ---

    @Test
    void aStudentWhoHoldsAnExemptScholarshipPaysNoFeeAndTheOtherOneDoes() throws SQLException {
        Pay pay = payer();
        UUID scholarship = approvedAward(pay, 0);
        activeRule(pay, 0, "5", "1000.00", List.of(scholarship));
        AuthenticatedActor reader = actorOf(pay.institution(), "cashier");

        LateFeeSimulationView exempt = simulate().simulate(reader, request(), pay.student(0), null, null);
        LateFeeSimulationView owes = simulate().simulate(reader, request(), pay.student(1), null, null);

        assertThat(exempt.lines().get(0).status()).isEqualTo("exempt");
        assertThat(exempt.lines().get(0).exemptedBy()).extracting(LateFeeSimulationView.ExemptScholarship::id)
                .containsExactly(scholarship);
        assertThat(exempt.lines().get(0).exemptedBy().get(0).code()).isEqualTo("BECA-EXENTA");
        assertThat(exempt.totalFee()).isEqualTo(hnl("0"));
        assertThat(owes.lines().get(0).status()).isEqualTo("fee");
        assertThat(owes.totalFee()).isEqualTo(hnl("44.00"));
    }

    @Test
    void anAwardThatIsStillPendingDoesNotExempt() throws SQLException {
        Pay pay = payer();
        UUID scholarship = award(pay, 0, false);
        activeRule(pay, 0, "5", "1000.00", List.of(scholarship));

        LateFeeSimulationView view = simulate().simulate(actorOf(pay.institution(), "cashier"), request(), pay.student(0), null,
                null);

        assertThat(view.lines().get(0).status()).isEqualTo("fee");
    }

    @Test
    void aRuleCannotExemptAScholarshipOfAnotherInstitution() throws SQLException {
        Pay mine = payer();
        Pay theirs = payer();
        UUID foreign = approvedAward(theirs, 0);

        assertThatThrownBy(() -> manage().register(actorOf(mine.institution(), "administrator"), request(), 0, "fixed",
                new MoneyText("50.00", "HNL"), null, new MoneyText("100.00", "HNL"), List.of(foreign), TODAY))
                .isInstanceOf(com.confia.collections.domain.InvalidDunningRuleValueException.class);
        assertThat(count(mine, "collections_dunning_rule")).isZero();
    }

    @Test
    void theExemptScholarshipsOfARuleAreInsertOnlyAndTheDatabaseRefusesAnUnknownOrForeignOne() throws SQLException {
        Pay mine = payer();
        Pay theirs = payer();
        UUID scholarship = approvedAward(mine, 0);
        UUID foreign = approvedAward(theirs, 0);
        DunningRuleView rule = activeRule(mine, 0, "5", "1000.00", List.of(scholarship));
        String insert = "insert into collections_dunning_rule_exemption (institution_id, rule_id, scholarship_id) values (?, ?, ?)";

        assertThat(scalar(mine.institution(), "select count(*) from collections_dunning_rule_exemption where institution_id = ?",
                mine.institution())).isEqualTo(1);
        for (Object[] attempt : new Object[][] {{rule.id(), UUID.randomUUID(), "scholarship_fk"}, {rule.id(), foreign, "scholarship_fk"},
                {UUID.randomUUID(), scholarship, "rule_fk"}, {rule.id(), scholarship, "exemption_pk"}}) {
            try (Connection c = StaffRoleFixtures.ownerTransaction(mine.institution())) {
                assertThatThrownBy(() -> exec(c, insert, mine.institution(), attempt[0], attempt[1])).isInstanceOf(SQLException.class)
                        .hasMessageContaining((String) attempt[2]);
            }
        }
        for (String statement : List.of(
                "update collections_dunning_rule_exemption set scholarship_id = gen_random_uuid() where institution_id = ?",
                "delete from collections_dunning_rule_exemption where institution_id = ?")) {
            try (Connection c = StaffRoleFixtures.ownerTransaction(mine.institution())) {
                assertThatThrownBy(() -> exec(c, statement, mine.institution())).isInstanceOf(SQLException.class)
                        .hasMessageContaining("insert-only");
            }
        }
        try (Connection c = StaffRoleFixtures.ownerTransaction(mine.institution())) {
            assertThatThrownBy(() -> exec(c, "truncate collections_dunning_rule_exemption")).isInstanceOf(SQLException.class)
                    .hasMessageContaining("insert-only");
        }
        assertThat(scalar(mine.institution(), "select count(*) from collections_dunning_rule_exemption where institution_id = ?",
                mine.institution())).isEqualTo(1);
    }

    // --- Isolation and the rules of the use case ---

    @Test
    void anotherInstitutionNeitherSimulatesTheStudentNorUsesTheRuleOfThisOne() throws SQLException {
        Pay mine = payer();
        Pay theirs = payer();
        DunningRuleView rule = activeRule(mine, 0, "5", "1000.00", List.of());
        AuthenticatedActor stranger = actorOf(theirs.institution(), "cashier");
        AuthenticatedActor reader = actorOf(mine.institution(), "cashier");

        assertThatThrownBy(() -> simulate().simulate(stranger, request(), mine.student(0), null, null))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> simulate().simulate(stranger, request(), theirs.student(0), null, null))
                .as("their own student, but no rule of their own: the rule of ours is invisible to them")
                .isInstanceOf(NoActiveDunningRuleException.class);
        assertThatThrownBy(() -> simulate().simulate(stranger, request(), theirs.student(0), null, rule.id()))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> simulate().simulate(reader, request(), theirs.student(0), null, null))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThat(scalar(theirs.institution(), "select count(*) from shared_audit_log where institution_id = ? and action like "
                + "'collections.dunning-simulation%'", theirs.institution())).isZero();
    }

    @Test
    void aRuleActivatedToStartLaterGovernsOnlyFromItsStartAndTheClosedOneUntilTheDayBefore() throws SQLException {
        Pay pay = payer();
        AuthenticatedActor reader = actorOf(pay.institution(), "cashier");
        DunningRuleView current = activeRule(pay, 0, "10", "500.00", List.of());
        DunningRuleView later = manage().register(actorOf(pay.institution(), "administrator"), request(), 0, "fixed",
                new MoneyText("75.00", "HNL"), null, new MoneyText("100.00", "HNL"), List.of(), TODAY.plusDays(10));
        manage().activate(actorOf(pay.institution(), "super_admin"), request(), later.id());

        LateFeeSimulationView beforeTheStart = simulate().simulate(reader, request(), pay.student(0), TODAY.plusDays(9), null);
        LateFeeSimulationView fromTheStart = simulate().simulate(reader, request(), pay.student(0), TODAY.plusDays(10), null);

        assertThat(beforeTheStart.ruleId()).isEqualTo(current.id());
        assertThat(beforeTheStart.ruleStatus()).isEqualTo("closed");
        assertThat(fromTheStart.ruleId()).isEqualTo(later.id());
        assertThat(fromTheStart.ruleStatus()).isEqualTo("active");
    }

    @Test
    void withoutARuleInForceThereIsNothingToSimulateAndAPendingRuleCanBeSimulatedByName() throws SQLException {
        Pay pay = payer();
        AuthenticatedActor reader = actorOf(pay.institution(), "cashier");

        assertThatThrownBy(() -> simulate().simulate(reader, request(), pay.student(0), null, null))
                .isInstanceOf(NoActiveDunningRuleException.class);

        DunningRuleView pending = manage().register(actorOf(pay.institution(), "administrator"), request(), 0, "fixed",
                new MoneyText("75.00", "HNL"), null, new MoneyText("100.00", "HNL"), List.of(), TODAY);
        LateFeeSimulationView view = simulate().simulate(reader, request(), pay.student(0), null, pending.id());
        assertThat(view.ruleStatus()).isEqualTo("pending");
        assertThat(view.totalFee()).isEqualTo(hnl("75.00"));
        assertThat(scalar(pay.institution(), "select count(*) from collections_dunning_rule where institution_id = ? "
                + "and status = 'pending'", pay.institution())).isEqualTo(1);
    }

    // --- Seeding awards ---

    private UUID approvedAward(Pay pay, int student) throws SQLException {
        return award(pay, student, true);
    }

    /** A scholarship of 25 % over the concept and an award of it to the student, approved by another person or left pending. */
    private UUID award(Pay pay, int student, boolean approve) throws SQLException {
        AuthenticatedActor administrator = actorOf(pay.institution(), "administrator");
        AuthenticatedActor coordinator = actorOf(pay.institution(), "academic_coordinator");
        AuthenticatedActor otherAdministrator = actorOf(pay.institution(), "super_admin");
        ScholarshipView scholarship = new ManageScholarships(transactionRunner(), new JooqScholarshipRepository(dsl),
                new JooqAwardRepository(dsl), new JooqPaymentConceptDirectory(dsl), new JooqAuditLogWriter(dsl), Clock.systemUTC())
                .create(administrator, request(), "BECA-EXENTA", new ManageScholarships.Draft("Beca exenta de mora", "PERCENTAGE",
                        "25", null, null, Set.of(pay.env().concept())));
        UUID year = yearOf(pay.institution());
        AwardView award = new RequestAward(transactionRunner(), new JooqScholarshipRepository(dsl), new JooqAwardRepository(dsl),
                new JooqAwardDecisionRepository(dsl), new JooqStudentDirectory(dsl), new JooqAcademicStructureDirectory(dsl),
                new JooqAuditLogWriter(dsl), Clock.systemUTC()).request(coordinator, request(),
                        new RequestAward.Command(scholarship.id(), pay.student(student), year, LocalDate.of(2027, 2, 1),
                                LocalDate.of(2027, 6, 30)));
        if (approve) {
            new DecideAward(transactionRunner(), new JooqScholarshipRepository(dsl), new JooqAwardRepository(dsl),
                    new JooqAwardDecisionRepository(dsl), new JooqStudentDirectory(dsl), new JooqAuditLogWriter(dsl),
                    Clock.systemUTC()).approve(otherAdministrator, request(), "approve-" + UUID.randomUUID(), award.id());
        }
        return scholarship.id();
    }

    private UUID yearOf(UUID institution) throws SQLException {
        try (Connection c = StaffRoleFixtures.ownerTransaction(institution);
                PreparedStatement s = c.prepareStatement("select id from organization_academic_year where institution_id = ?")) {
            s.setObject(1, institution);
            try (ResultSet rs = s.executeQuery()) {
                rs.next();
                return rs.getObject(1, UUID.class);
            }
        }
    }
}
