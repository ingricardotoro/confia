package com.confia.collections.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.collections.application.ManageDunningRules.MoneyText;
import com.confia.collections.domain.ChargeBalance;
import com.confia.collections.domain.InvalidDunningRuleStateException;
import com.confia.collections.domain.InvalidDunningRuleValueException;
import com.confia.collections.domain.NoActiveDunningRuleException;
import com.confia.collections.domain.ResourceNotFoundException;
import com.confia.kernel.CurrencyCode;
import com.confia.kernel.InstitutionId;
import com.confia.kernel.Money;
import com.confia.shared.audit.AuditEntry;
import com.confia.shared.audit.AuditLogWriter;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.AuthenticationMethod;
import com.confia.shared.security.TransactionRunner;
import com.confia.students.application.directory.StudentDirectory;
import com.confia.students.application.directory.StudentRef;
import com.confia.support.JdbcStubTransactions;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * The simulation of the late fee over in-memory ports (docs/cortes/collections-dunning-rules.md, A1): which rule it uses, the cutoff
 * day it accepts, the exempt scholarships it asks about, what it audits, and that it writes nothing but the audit entry.
 */
class SimulateLateFeesTest {

    private static final Instant NOW = Instant.parse("2027-02-20T15:00:00Z");
    private static final LocalDate TODAY = LocalDate.of(2027, 2, 20);
    private static final LocalDate DUE = LocalDate.of(2027, 2, 5);

    private final List<String> transactionCalls = new ArrayList<>();
    private final List<AuditEntry> audit = new ArrayList<>();
    private final TransactionRunner runner = JdbcStubTransactions.runner(transactionCalls);
    private final AuditLogWriter auditWriter = audit::add;
    private final UUID institutionUuid = UUID.randomUUID();
    private final InstitutionId institution = new InstitutionId(institutionUuid);
    private final AuthenticatedActor registrant = actor(institutionUuid);
    private final AuthenticatedActor approver = actor(institutionUuid);
    private final String requestId = UUID.randomUUID().toString();
    private final InMemoryDunningRules rules = new InMemoryDunningRules();
    private final UUID student = UUID.randomUUID();
    private final UUID scholarship = UUID.randomUUID();
    private final Set<UUID> heldByStudent = new java.util.HashSet<>();
    private final List<ChargeBalance> charges = new ArrayList<>();
    private final List<String> readOrder = new ArrayList<>();
    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    private final StudentDirectory students = new StudentDirectory() {
        @Override
        public Optional<StudentRef> find(InstitutionId id, UUID studentId) {
            return id.equals(institution) && studentId.equals(student)
                    ? Optional.of(new StudentRef(studentId, "E-1", "Ana", "Prueba", true)) : Optional.empty();
        }

        @Override
        public Optional<StudentRef> lock(InstitutionId id, UUID studentId) {
            return find(id, studentId);
        }

        @Override
        public Map<UUID, StudentRef> findAll(InstitutionId id, Collection<UUID> ids) {
            return Map.of();
        }

        @Override
        public Map<String, StudentRef> findByExternalRefs(InstitutionId id, Collection<String> refs) {
            return Map.of();
        }
    };
    private final StudentBalanceReader balances = (id, studentId) -> {
        readOrder.add("balances");
        return List.copyOf(charges);
    };
    private final ScholarshipExemptionReader scholarships = new ScholarshipExemptionReader() {
        @Override
        public Map<UUID, String> codesOf(InstitutionId id, Collection<UUID> ids) {
            Map<UUID, String> found = new HashMap<>();
            ids.forEach(one -> found.put(one, "BECA-" + one.toString().substring(0, 4)));
            return found;
        }

        @Override
        public Map<UUID, String> heldBy(InstitutionId id, UUID studentId, LocalDate on, Collection<UUID> ids) {
            readOrder.add("held " + on);
            Map<UUID, String> held = new HashMap<>();
            ids.stream().filter(heldByStudent::contains).forEach(one -> held.put(one, "BECA-HELD"));
            return held;
        }
    };

    private final ManageDunningRules manage = new ManageDunningRules(runner, rules, scholarships, auditWriter, clock);
    private final SimulateLateFees simulate = new SimulateLateFees(runner, rules, students, balances, scholarships, auditWriter,
            clock);

    private static AuthenticatedActor actor(UUID institutionId) {
        return new AuthenticatedActor(UUID.randomUUID(), institutionId, UUID.randomUUID(), UUID.randomUUID(),
                Set.of(AuthenticationMethod.PASSWORD), NOW, NOW.plusSeconds(900));
    }

    private static Money hnl(String amount) {
        return Money.of(amount, CurrencyCode.HNL);
    }

    private DunningRuleView registerPending(List<UUID> exempt) {
        return manage.register(registrant, requestId, 5, "fixed", new MoneyText("50.00", "HNL"), null,
                new MoneyText("200.00", "HNL"), exempt, TODAY);
    }

    private DunningRuleView activeRule(List<UUID> exempt) {
        return manage.activate(approver, requestId, registerPending(exempt).id());
    }

    private ChargeBalance overdueCharge(String total, String paid) {
        ChargeBalance charge = new ChargeBalance(UUID.randomUUID(), "MENS", DUE, hnl(total), hnl(paid), hnl("0"));
        charges.add(charge);
        return charge;
    }

    // --- The rule it uses ---

    @Test
    void itSimulatesTheRuleInForceAtTodayInHondurasByDefaultAndShowsEveryStep() {
        DunningRuleView rule = activeRule(List.of());
        ChargeBalance charge = overdueCharge("1000.00", "400.00");
        audit.clear();

        LateFeeSimulationView view = simulate.simulate(registrant, requestId, student, null, null);

        assertThat(view.ruleId()).isEqualTo(rule.id());
        assertThat(view.ruleStatus()).isEqualTo("active");
        assertThat(view.cutoff()).isEqualTo(TODAY);
        assertThat(view.studentId()).isEqualTo(student);
        assertThat(view.graceDays()).isEqualTo(5);
        assertThat(view.lines()).hasSize(1);
        LateFeeSimulationView.Line line = view.lines().get(0);
        assertThat(line.chargeId()).isEqualTo(charge.chargeId());
        assertThat(line.dueOn()).isEqualTo(DUE);
        assertThat(line.base()).isEqualTo(hnl("600.00"));
        assertThat(line.daysLate()).isEqualTo(15);
        assertThat(line.graceEndsOn()).isEqualTo(DUE.plusDays(5));
        assertThat(line.status()).isEqualTo("fee");
        assertThat(line.rawFee()).isEqualTo(hnl("50.00"));
        assertThat(line.fee()).isEqualTo(hnl("50.00"));
        assertThat(view.totalFee()).isEqualTo(hnl("50.00"));
    }

    @Test
    void aRuleActivatedToStartLaterIsNotUsedBeforeItsStartAndTheClosedRuleStaysInForceUntilItsLastDay() {
        DunningRuleView current = activeRule(List.of());
        DunningRuleView later = manage.register(registrant, requestId, 0, "fixed", new MoneyText("80.00", "HNL"), null,
                new MoneyText("200.00", "HNL"), List.of(), TODAY.plusDays(10));
        manage.activate(approver, requestId, later.id());
        overdueCharge("1000.00", "0");

        LateFeeSimulationView today = simulate.simulate(registrant, requestId, student, null, null);
        LateFeeSimulationView lastDayOfTheClosed = simulate.simulate(registrant, requestId, student, TODAY.plusDays(9), null);
        LateFeeSimulationView firstDayOfTheLater = simulate.simulate(registrant, requestId, student, TODAY.plusDays(10), null);

        assertThat(today.ruleId()).isEqualTo(current.id());
        assertThat(today.ruleStatus()).isEqualTo("closed");
        assertThat(today.totalFee()).isEqualTo(hnl("50.00"));
        assertThat(lastDayOfTheClosed.ruleId()).isEqualTo(current.id());
        assertThat(firstDayOfTheLater.ruleId()).isEqualTo(later.id());
        assertThat(firstDayOfTheLater.ruleStatus()).isEqualTo("active");
        assertThat(firstDayOfTheLater.totalFee()).isEqualTo(hnl("80.00"));
    }

    @Test
    void aRuleActivatedToStartLaterLeavesNothingInForceBeforeItsStartWhenNoneWasActive() {
        DunningRuleView later = manage.register(registrant, requestId, 0, "fixed", new MoneyText("80.00", "HNL"), null,
                new MoneyText("200.00", "HNL"), List.of(), TODAY.plusDays(10));
        manage.activate(approver, requestId, later.id());

        assertThatThrownBy(() -> simulate.simulate(registrant, requestId, student, null, null))
                .isInstanceOf(NoActiveDunningRuleException.class);
        assertThat(simulate.simulate(registrant, requestId, student, TODAY.plusDays(10), null).ruleId()).isEqualTo(later.id());
    }

    @Test
    void aFutureCutoffComputesTheDaysLateAtThatDayOnTheBalanceOfNow() {
        activeRule(List.of());
        overdueCharge("1000.00", "0");

        LateFeeSimulationView view = simulate.simulate(registrant, requestId, student, TODAY.plusDays(30), null);

        assertThat(view.cutoff()).isEqualTo(TODAY.plusDays(30));
        assertThat(view.lines().get(0).daysLate()).isEqualTo(45);
    }

    @Test
    void aCutoffInThePastIsRefusedBecauseTheBalanceIsTheOneOfNow() {
        activeRule(List.of());

        assertThatThrownBy(() -> simulate.simulate(registrant, requestId, student, TODAY.minusDays(1), null))
                .isInstanceOf(InvalidDunningRuleValueException.class);
        assertThatThrownBy(() -> simulate.simulate(registrant, requestId, student, LocalDate.of(2101, 1, 1), null))
                .isInstanceOf(InvalidDunningRuleValueException.class);
        assertThat(audit.stream().filter(entry -> entry.action().equals("collections.dunning-simulation.run"))).isEmpty();
    }

    @Test
    void withoutARuleInForceAndNoneNamedThereIsNothingToSimulate() {
        assertThatThrownBy(() -> simulate.simulate(registrant, requestId, student, null, null))
                .isInstanceOf(NoActiveDunningRuleException.class);
    }

    @Test
    void aPendingRuleNamedByTheCallerIsSimulatedWithoutActivatingIt() {
        DunningRuleView pending = registerPending(List.of());
        overdueCharge("1000.00", "0");

        LateFeeSimulationView view = simulate.simulate(registrant, requestId, student, null, pending.id());

        assertThat(view.ruleStatus()).isEqualTo("pending");
        assertThat(rules.findById(institution, pending.id()).orElseThrow().status().code()).as("still pending").isEqualTo("pending");
    }

    @Test
    void aClosedOrDiscardedRuleIsNotSimulatedAndAnUnknownOneIsNotFound() {
        DunningRuleView discarded = registerPending(List.of());
        manage.discard(registrant, requestId, discarded.id());

        assertThatThrownBy(() -> simulate.simulate(registrant, requestId, student, null, discarded.id()))
                .isInstanceOf(InvalidDunningRuleStateException.class);
        assertThatThrownBy(() -> simulate.simulate(registrant, requestId, student, null, UUID.randomUUID()))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    void aStudentOfAnotherInstitutionOrUnknownIsNotFoundAndNothingIsAudited() {
        activeRule(List.of());
        audit.clear();

        assertThatThrownBy(() -> simulate.simulate(actor(UUID.randomUUID()), requestId, student, null, null))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThatThrownBy(() -> simulate.simulate(registrant, requestId, UUID.randomUUID(), null, null))
                .isInstanceOf(ResourceNotFoundException.class);
        assertThat(audit).isEmpty();
    }

    // --- The exemption ---

    @Test
    void theScholarshipsAskedAboutAreOnlyTheOnesTheRuleExemptsAtTheCutoffDayAndAnExemptStudentPaysNothing() {
        activeRule(List.of(scholarship));
        overdueCharge("1000.00", "0");
        heldByStudent.add(scholarship);

        LateFeeSimulationView view = simulate.simulate(registrant, requestId, student, TODAY.plusDays(3), null);

        assertThat(readOrder).contains("held " + TODAY.plusDays(3));
        assertThat(view.lines().get(0).status()).isEqualTo("exempt");
        assertThat(view.lines().get(0).exemptedBy()).extracting(LateFeeSimulationView.ExemptScholarship::code)
                .containsExactly("BECA-HELD");
        assertThat(view.totalFee()).isEqualTo(hnl("0"));
    }

    @Test
    void aRuleWithNoExemptScholarshipsDoesNotAskAboutThem() {
        activeRule(List.of());
        overdueCharge("1000.00", "0");

        simulate.simulate(registrant, requestId, student, null, null);

        assertThat(readOrder).containsExactly("balances");
    }

    // --- What it writes ---

    @Test
    void itWritesNoRuleAndOneAuditEntryWithCountsAndNoPersonalDatum() {
        DunningRuleView rule = activeRule(List.of());
        overdueCharge("1000.00", "0");
        overdueCharge("200.00", "0");
        audit.clear();
        int rows = rules.rows.size();
        rules.writes.clear();

        simulate.simulate(registrant, requestId, student, null, null);

        assertThat(rules.rows).hasSize(rows);
        assertThat(rules.writes).isEmpty();
        assertThat(audit).hasSize(1);
        AuditEntry entry = audit.get(0);
        assertThat(entry.action()).isEqualTo("collections.dunning-simulation.run");
        assertThat(entry.entityType()).isEqualTo("collections.dunning_simulation");
        assertThat(entry.entityId()).isEqualTo(student.toString());
        assertThat(entry.actorId()).isEqualTo(registrant.accountId());
        assertThat(entry.afterValue()).contains("\"ruleId\":\"" + rule.id() + "\"").contains("\"cutoff\":\"" + TODAY + "\"")
                .contains("\"lineCount\":2").contains("\"totalFee\":\"100.0000\"").doesNotContain("Ana").doesNotContain("Prueba");
        assertThat(transactionCalls).contains("commit");
    }
}
