package com.confia.bootstrap.admin;

import com.confia.catalog.infrastructure.wiring.CatalogConfiguration;
import com.confia.collections.infrastructure.wiring.CollectionsConfiguration;
import com.confia.collections.web.wiring.CollectionsWebConfiguration;
import com.confia.catalog.web.wiring.CatalogWebConfiguration;
import com.confia.cashbox.infrastructure.wiring.CashboxConfiguration;
import com.confia.cashbox.web.wiring.CashboxWebConfiguration;
import com.confia.charges.infrastructure.wiring.ChargesConfiguration;
import com.confia.charges.web.wiring.ChargesWebConfiguration;
import com.confia.payments.infrastructure.wiring.PaymentsConfiguration;
import com.confia.payments.web.wiring.PaymentsWebConfiguration;
import com.confia.scholarships.infrastructure.wiring.ScholarshipsConfiguration;
import com.confia.scholarships.web.wiring.ScholarshipsWebConfiguration;
import com.confia.ledger.infrastructure.wiring.LedgerConfiguration;
import com.confia.ledger.web.wiring.LedgerWebConfiguration;
import com.confia.guardians.infrastructure.wiring.GuardiansConfiguration;
import com.confia.guardians.web.wiring.GuardiansWebConfiguration;
import com.confia.identity.infrastructure.wiring.IdentityConfiguration;
import com.confia.identity.web.wiring.IdentityWebConfiguration;
import com.confia.imports.infrastructure.wiring.ImportsConfiguration;
import com.confia.imports.web.wiring.ImportsWebConfiguration;
import com.confia.invoicing.infrastructure.wiring.InvoicingConfiguration;
import com.confia.invoicing.web.wiring.InvoicingWebConfiguration;
import com.confia.organization.infrastructure.wiring.AcademicStructureConfiguration;
import com.confia.organization.infrastructure.wiring.OrganizationConfiguration;
import com.confia.organization.web.wiring.OrganizationWebConfiguration;
import com.confia.shared.jobs.infrastructure.wiring.JobSchedulingConfiguration;
import com.confia.shared.observability.health.HealthProbeRoutesConfiguration;
import com.confia.shared.observability.health.ReadinessDatabaseHealthConfiguration;
import com.confia.shared.observability.metrics.ObservabilityMetricsConfiguration;
import com.confia.shared.platform.infrastructure.SharedPlatformConfiguration;
import com.confia.shared.security.RateLimiterConfiguration;
import com.confia.shared.security.csrf.CsrfConfiguration;
import com.confia.shared.security.token.SessionTokenConfiguration;
import com.confia.shared.web.edge.AdminSecurityConfiguration;
import com.confia.shared.web.edge.AuthorizationConfiguration;
import com.confia.shared.web.edge.IdempotencyEdgeConfiguration;
import com.confia.shared.web.edge.MultipartEdgeConfiguration;
import com.confia.shared.web.edge.RequiredDelayConfiguration;
import com.confia.shared.web.edge.SessionCookieConfiguration;
import com.confia.shared.web.edge.ThrottlingConfiguration;
import com.confia.shared.web.edge.WebEdgeConfiguration;
import com.confia.shared.web.openapi.ContractSchemas;
import com.confia.shared.web.openapi.ProcessApiInfo;
import com.confia.students.infrastructure.wiring.EnrollmentsConfiguration;
import com.confia.students.infrastructure.wiring.StudentsConfiguration;
import com.confia.students.web.wiring.EnrollmentsWebConfiguration;
import com.confia.students.web.wiring.StudentsWebConfiguration;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.actuate.endpoint.web.WebMvcHealthEndpointExtensionAutoConfiguration;
import org.springframework.boot.webmvc.autoconfigure.error.ErrorMvcAutoConfiguration;
import org.springframework.context.annotation.Import;

/**
 * Administrative process entry point (ADR-0003, ADR-0013, ADR-0024). It declares everything this
 * process loads with {@code @Import}, never with a component scan: a class enters this context
 * only if it is written below, so a portal-only or worker-only component cannot arrive by
 * accident. This process registers the shared platform wiring (decision 2 of
 * web-edge-foundations), the {@code identity} module's use cases and secrets (decision 3), the
 * adapter that resolves the current institution from the authenticated token ({@code organization},
 * session-tokens-and-web-layer decision 6; ADR-0009), the academic structure of {@code organization}
 * with its controllers, the student registry of {@code students} with its controller, and the web edge: the request filters, the
 * Problem Details catalog and the deny-by-default security chain (decisions 4 to 8), the rate
 * limiter at the edge with the adapter of its capacity signal (decision 17), the materializer of
 * the required delay (decision 18), and the HTTP edge of idempotency (decision 19).
 *
 * <p>Registering a module here is a visible two-line change: its public configuration in the
 * {@code @Import} list and its package in {@code ProcessBeanPolicy}, which the isolation test
 * checks against the started context.
 *
 * <p>This is the only process with a {@code DataSource} (decision D5 of web-edge-foundations): the
 * portal and the worker keep excluding {@code DataSourceAutoConfiguration}. The JDBC URL comes from
 * {@code SPRING_DATASOURCE_URL} and the pool connects lazily, so this process starts without a
 * reachable database and never migrates at startup.
 *
 * <p>Two autoconfigurations are excluded (decisions 4 and 5). {@link
 * UserDetailsServiceAutoConfiguration} would register an in-memory user and log a generated
 * password, which CLAUDE.md regla 11 forbids and nothing here uses. {@link
 * ErrorMvcAutoConfiguration} would register the {@code /error} controller and its white page, which
 * the chain would have to authorize; without it the route map of the process holds no route that
 * this change did not choose.
 *
 * <p>The three auto-configurations of the db-scheduler starter are excluded by name
 * (background-jobs-with-db-scheduler decision 4): the three processes share one artifact, so the
 * library is on this class path, but only the worker runs jobs (ADR-0016). Names, not classes, so
 * that {@code com.github.kagkarlsson} stays confined to {@code shared.jobs.infrastructure}.
 * {@code StarterAutoConfigurationExcludedTest} reads the starter's own list and fails the build
 * naming any entry missing here. A property such as {@code db-scheduler.enabled=false} is not
 * used: an environment can flip a property, not the code of an entry point.
 *
 * <p>The health probes (dockerfiles-and-local-compose decision 4): {@link HealthProbeRoutesConfiguration} and {@link ReadinessDatabaseHealthConfiguration}
 * serves {@code GET /health/live} and {@code GET /health/ready}, and the framework's own mapping for the
 * additional paths of the probe groups is excluded because it takes one segment only (probe P-2).
 *
 * <p>The class is public only so the launcher in the parent package can start it; nothing else
 * may reference it (enforced by ArchUnit).
 */
@SpringBootConfiguration
@EnableAutoConfiguration(exclude = {UserDetailsServiceAutoConfiguration.class,
        ErrorMvcAutoConfiguration.class, WebMvcHealthEndpointExtensionAutoConfiguration.class}, excludeName = {
        "com.github.kagkarlsson.scheduler.boot.autoconfigure.DbSchedulerAutoConfiguration",
        "com.github.kagkarlsson.scheduler.boot.autoconfigure.DbSchedulerMetricsAutoConfiguration",
        "com.github.kagkarlsson.scheduler.boot.autoconfigure.DbSchedulerActuatorAutoConfiguration"})
@Import({ContractSchemas.class, ProcessApiInfo.class, SharedPlatformConfiguration.class,
        IdentityConfiguration.class, IdentityWebConfiguration.class, OrganizationConfiguration.class,
        AcademicStructureConfiguration.class, OrganizationWebConfiguration.class,
        StudentsConfiguration.class, StudentsWebConfiguration.class, EnrollmentsConfiguration.class,
        EnrollmentsWebConfiguration.class, GuardiansConfiguration.class, GuardiansWebConfiguration.class,
        ImportsConfiguration.class, ImportsWebConfiguration.class,
        CatalogConfiguration.class, CatalogWebConfiguration.class, ChargesConfiguration.class,
        ChargesWebConfiguration.class, CashboxConfiguration.class, CashboxWebConfiguration.class, PaymentsConfiguration.class,
        PaymentsWebConfiguration.class, ScholarshipsConfiguration.class, ScholarshipsWebConfiguration.class,
        LedgerConfiguration.class, LedgerWebConfiguration.class, InvoicingConfiguration.class,
        InvoicingWebConfiguration.class, CollectionsConfiguration.class, CollectionsWebConfiguration.class,
        WebEdgeConfiguration.class, AdminSecurityConfiguration.class,
        ObservabilityMetricsConfiguration.class, RateLimiterConfiguration.class,
        ThrottlingConfiguration.class, RequiredDelayConfiguration.class, IdempotencyEdgeConfiguration.class,
        MultipartEdgeConfiguration.class,
        SessionTokenConfiguration.class, CsrfConfiguration.class,
        SessionCookieConfiguration.class, JobSchedulingConfiguration.class,
        AuthorizationConfiguration.class,
        HealthProbeRoutesConfiguration.class, ReadinessDatabaseHealthConfiguration.class})
public class AdminApplication {
}
