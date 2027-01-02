package com.confia.collections.infrastructure.wiring;

import com.confia.collections.application.DunningRuleRepository;
import com.confia.collections.application.ManageDunningRules;
import com.confia.collections.application.ScholarshipExemptionReader;
import com.confia.collections.application.SimulateLateFees;
import com.confia.collections.application.StudentBalanceReader;
import com.confia.collections.infrastructure.JooqDunningRuleRepository;
import com.confia.collections.infrastructure.PaymentsStudentBalanceReader;
import com.confia.collections.infrastructure.ScholarshipsExemptionReader;
import com.confia.payments.application.api.OutstandingCharges;
import com.confia.scholarships.application.api.ScholarshipExemptions;
import com.confia.shared.audit.AuditLogWriter;
import com.confia.shared.security.TransactionRunner;
import com.confia.students.application.directory.StudentDirectory;
import java.time.Clock;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The public configuration of {@code collections} for the administrative process (docs/cortes/collections-dunning-rules.md;
 * ADR-0024): the jOOQ adapter of the late-fee rules, the adapters of the public APIs of {@code payments} and {@code scholarships},
 * and the use cases over them. The controller is registered by {@code CollectionsWebConfiguration}. It needs a {@link DSLContext},
 * the transactional component, the audit writer and a clock, which only the administrative process has.
 */
@Configuration(proxyBeanMethods = false)
public class CollectionsConfiguration {

    @Bean
    DunningRuleRepository dunningRuleRepository(DSLContext dsl) {
        return new JooqDunningRuleRepository(dsl);
    }

    @Bean
    ScholarshipExemptionReader scholarshipExemptionReader(ScholarshipExemptions exemptions) {
        return new ScholarshipsExemptionReader(exemptions);
    }

    @Bean
    StudentBalanceReader studentBalanceReader(OutstandingCharges outstanding) {
        return new PaymentsStudentBalanceReader(outstanding);
    }

    @Bean
    ManageDunningRules manageDunningRules(TransactionRunner transactionRunner, DunningRuleRepository rules,
            ScholarshipExemptionReader scholarships, AuditLogWriter auditLogWriter, Clock clock) {
        return new ManageDunningRules(transactionRunner, rules, scholarships, auditLogWriter, clock);
    }

    @Bean
    SimulateLateFees simulateLateFees(TransactionRunner transactionRunner, DunningRuleRepository rules,
            StudentDirectory students, StudentBalanceReader balances, ScholarshipExemptionReader scholarships,
            AuditLogWriter auditLogWriter, Clock clock) {
        return new SimulateLateFees(transactionRunner, rules, students, balances, scholarships, auditLogWriter, clock);
    }
}
