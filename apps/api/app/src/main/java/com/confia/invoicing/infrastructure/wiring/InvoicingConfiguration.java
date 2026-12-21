package com.confia.invoicing.infrastructure.wiring;

import com.confia.invoicing.application.CaiRangeRepository;
import com.confia.invoicing.application.ManageCaiRanges;
import com.confia.invoicing.domain.AlertThresholds;
import com.confia.invoicing.infrastructure.JooqCaiRangeRepository;
import com.confia.shared.audit.AuditLogWriter;
import com.confia.shared.security.TransactionRunner;
import java.time.Clock;
import org.jooq.DSLContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The public configuration of {@code invoicing} for the administrative process (docs/cortes/invoicing-cai-ranges.md;
 * ADR-0024): the jOOQ adapter of the CAI ranges and the use case over it. The controller is registered by {@code
 * InvoicingWebConfiguration}. It needs a {@link DSLContext}, the transactional component, the audit writer and a clock,
 * which only the administrative process has.
 */
@Configuration(proxyBeanMethods = false)
public class InvoicingConfiguration {

    @Bean
    CaiRangeRepository caiRangeRepository(DSLContext dsl) {
        return new JooqCaiRangeRepository(dsl);
    }

    /**
     * The alert thresholds are the provisional ones of docs/04, section 5 (PENDING VALIDATION WITH THE ACCOUNTANT); the
     * day an institution can configure its own, this bean is the one place that reads them.
     */
    @Bean
    ManageCaiRanges manageCaiRanges(TransactionRunner transactionRunner, CaiRangeRepository ranges,
            AuditLogWriter auditLogWriter, Clock clock) {
        return new ManageCaiRanges(transactionRunner, ranges, auditLogWriter, clock, AlertThresholds.provisional());
    }
}
