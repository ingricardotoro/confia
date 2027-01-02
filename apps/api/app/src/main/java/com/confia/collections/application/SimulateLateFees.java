package com.confia.collections.application;

import com.confia.collections.domain.ChargeBalance;
import com.confia.collections.domain.CollectionsCalendar;
import com.confia.collections.domain.DunningRule;
import com.confia.collections.domain.InvalidDunningRuleStateException;
import com.confia.collections.domain.InvalidDunningRuleValueException;
import com.confia.collections.domain.LateFeeCalculation;
import com.confia.collections.domain.LateFeeSimulation;
import com.confia.collections.domain.NoActiveDunningRuleException;
import com.confia.collections.domain.ResourceNotFoundException;
import com.confia.kernel.InstitutionId;
import com.confia.shared.audit.AuditLogWriter;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.TransactionRunner;
import com.confia.students.application.directory.StudentDirectory;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Simulates the late fee of one student at a cutoff date (docs/cortes/collections-dunning-rules.md, A1): it reads the open charges
 * of the student with what is pending on each, applies the rule line by line with {@link LateFeeCalculation} and answers the breakdown.
 * It is read-only for the business: it persists no fee and posts nothing to the ledger (S7). It does write one audit entry in the same
 * transaction, because reading the finances of a student, a minor, is access to personal data.
 *
 * <p>The base is what is pending when the simulation runs, after the payments already registered. A cutoff day in the past would pair
 * today's balance with a past day, so it is refused: the cutoff is today (the default) or later, and a later day answers "if nothing
 * else is paid until then". The rule is the one in force, or the pending one the caller names; a closed or discarded rule is not
 * simulated. A student of another institution looks the same as one that does not exist.
 */
public final class SimulateLateFees {

    private static final LocalDate LATEST = LocalDate.of(2100, 12, 31);

    private final TransactionRunner transactionRunner;
    private final DunningRuleRepository rules;
    private final StudentDirectory students;
    private final StudentBalanceReader balances;
    private final ScholarshipExemptionReader scholarships;
    private final AuditLogWriter auditLogWriter;
    private final Clock clock;

    public SimulateLateFees(TransactionRunner transactionRunner, DunningRuleRepository rules, StudentDirectory students,
            StudentBalanceReader balances, ScholarshipExemptionReader scholarships, AuditLogWriter auditLogWriter,
            Clock clock) {
        this.transactionRunner = Objects.requireNonNull(transactionRunner, "transactionRunner");
        this.rules = Objects.requireNonNull(rules, "rules");
        this.students = Objects.requireNonNull(students, "students");
        this.balances = Objects.requireNonNull(balances, "balances");
        this.scholarships = Objects.requireNonNull(scholarships, "scholarships");
        this.auditLogWriter = Objects.requireNonNull(auditLogWriter, "auditLogWriter");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * @param cutoff the day of Honduras to compute for, or {@code null} for today
     * @param ruleId the pending rule to simulate, or {@code null} for the one in force
     * @throws ResourceNotFoundException when the student or the named rule is not in the institution
     * @throws NoActiveDunningRuleException when no rule is named and none is in force
     * @throws InvalidDunningRuleStateException when the named rule is closed or discarded
     * @throws InvalidDunningRuleValueException when the cutoff is before today
     */
    public LateFeeSimulationView simulate(AuthenticatedActor actor, String requestId, UUID studentId, LocalDate cutoff,
            UUID ruleId) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(studentId, "studentId");
        UUID auditRequestId = CollectionsAudit.requestId(Objects.requireNonNull(requestId, "requestId"));
        InstitutionId institution = new InstitutionId(actor.institutionId());
        LocalDate today = CollectionsCalendar.today(clock);
        LocalDate day = cutoff == null ? today : cutoff;
        if (day.isBefore(today) || day.isAfter(LATEST)) {
            throw new InvalidDunningRuleValueException();
        }
        // Read-write on purpose: the audit entry of the access is written in the same transaction.
        return transactionRunner.execute(actor.securityContext(auditRequestId.toString()), () -> {
            students.find(institution, studentId).orElseThrow(ResourceNotFoundException::new);
            DunningRule rule;
            if (ruleId == null) {
                // The rule that governs the cutoff day, which a rule activated to start later does not do before its start.
                rule = rules.findInForce(institution, day).orElseThrow(NoActiveDunningRuleException::new);
            } else {
                rule = rules.findById(institution, ruleId).orElseThrow(ResourceNotFoundException::new);
                if (!rule.simulable()) {
                    throw new InvalidDunningRuleStateException();
                }
            }
            List<ChargeBalance> charges = balances.chargesOf(institution, studentId);
            Map<UUID, String> held = rule.exemptScholarshipIds().isEmpty() ? Map.of()
                    : scholarships.heldBy(institution, studentId, day, rule.exemptScholarshipIds());
            LateFeeSimulation simulation = LateFeeCalculation.simulate(rule, day, charges, held.keySet());
            auditLogWriter.append(CollectionsAudit.simulationRun(actor, auditRequestId, studentId, rule.id(), day, simulation));
            return LateFeeSimulationView.of(studentId, rule, simulation, held);
        });
    }
}
