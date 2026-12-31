package com.confia.bootstrap;

import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * What one process may and may not contain, as reviewed code (ADR-0003, ADR-0024). Registering a
 * module in an entry point means editing this file in the same pull request: the allow-list fails
 * closed, so a {@code com.confia} bean whose package is not listed breaks the build.
 *
 * <p>A package matches an entry when it equals it or sits below it ({@code entry + "."}), never by
 * bare textual prefix: {@code com.confia.bootstrap} is not covered by {@code
 * com.confia.bootstrap.portal}.
 *
 * @param process the {@code APP_PROFILE} value that starts this process
 * @param entryPackage the package of the process entry point
 * @param allowedPackages every {@code com.confia} package this process may register beans from
 * @param forbiddenPackages named packages that must never appear, with the reason; evaluated in
 *     addition to the allow-list and on any bean, whether or not it is a {@code com.confia} one
 */
record ProcessBeanPolicy(String process, String entryPackage, Set<String> allowedPackages,
        Map<String, String> forbiddenPackages) {

    private static final String SCHEDULER_PACKAGE = "com.github.kagkarlsson";
    private static final String SCHEDULER_REASON = "only the worker runs db-scheduler (ADR-0016)";
    private static final String OTHER_ENTRY_POINT = "another process entry point (ADR-0003)";
    private static final String ADMIN_MODULE = "administrative module (ADR-0003)";
    private static final String ADMIN_AUTHORIZATION =
            "the permission list and the decider are administrative only: the portal decides "
                    + "nothing by staff permission (ADR-0027)";
    private static final String WEB_EDGE =
            "the worker never serves the OpenAPI surface or any other part of the web edge: "
                    + "no filters, no security chain (ADR-0003; web-edge-foundations decision 4)";
    private static final String SPRING_SECURITY =
            "the worker has no security chain and no security bean (web-edge-foundations "
                    + "decision 4)";
    private static final String TOKEN_PACKAGE = "com.confia.shared.security.token";
    private static final String CSRF_PACKAGE = "com.confia.shared.security.csrf";
    private static final String CSRF_REASON =
            "the CSRF token key and component belong to the administrative cookie routes only";
    private static final String SESSION_PACKAGE = "com.confia.shared.web.session";
    private static final String SESSION_COOKIE_REASON =
            "credential in a cookie of the administrative domain: only the administrative process "
                    + "issues or reads the session cookie";
    private static final String ADMIN_SIGNING_KEYS =
            "administrative signing keys, ADR-0005 check 14 (the portal and the worker never hold a "
                    + "signing key ring)";
    private static final String ADMIN_WIRING =
            "the production data access wiring is administrative only (web-edge-foundations D5)";

    private static final String WORKER_NO_COLUMN_KEY =
            "the worker holds no column-encryption key";

    private static final String STAFF_INSTITUTION =
            "the institution is resolved from an administrative token, which only the "
                    + "administrative process verifies (ADR-0009)";

    static final ProcessBeanPolicy ADMIN = new ProcessBeanPolicy("admin",
            "com.confia.bootstrap.admin",
            Set.of("com.confia.bootstrap.admin", "com.confia.shared.web.openapi",
                    // The sensitive log guard, installed before the first bean by the initializer
                    // every entry point adds (background-jobs-with-db-scheduler decision 13).
                    "com.confia.shared.logging",
                    "com.confia.kernel", "com.confia.shared.platform.infrastructure",
                    "com.confia.shared.security", "com.confia.shared.crypto",
                    // The administrative signing key ring and its configuration (ADR-0005
                    // check 14). A parent entry already covers it by sub-package; it is listed so
                    // the non-vacuity check fails if the import is ever lost (exact, like every entry).
                    "com.confia.shared.security.token",
                    // The CSRF token component (session-endpoints-cookie-and-csrf decision 3):
                    // administrative only, exact like every entry.
                    "com.confia.shared.security.csrf",
                    // The cookie helper of the session (session-endpoints-cookie-and-csrf decision
                    // 5): administrative only, exact like every entry.
                    "com.confia.shared.web.session",
                    "com.confia.shared.infrastructure",
                    // The job scheduling client (background-jobs-with-db-scheduler decision 14):
                    // the port adapter, the strict serializer and the configuration that declares
                    // them. Administrative here; the worker has its own executor. Each is exact.
                    "com.confia.shared.jobs.infrastructure",
                    "com.confia.shared.jobs.infrastructure.wiring",
                    // The audit writer is the decorator that adds the request origin; it is the
                    // first bean whose class lives in this package (exact, like every entry).
                    "com.confia.shared.audit",
                    // The web edge: its configurations, the request filters and the Problem
                    // Details writer. Each is exact because the non-vacuity check compares by
                    // equality, and each contributes a bean (a configuration, a filter, the
                    // writer).
                    "com.confia.shared.web.edge", "com.confia.shared.web.request",
                    "com.confia.shared.web.problem",
                    // The rate limiter at the edge and the adapter of its capacity signal: the
                    // interceptor, the registry and the properties of the first, the metrics adapter
                    // of the second. Administrative only, and each exact for the same reason.
                    "com.confia.shared.web.ratelimit",
                    "com.confia.shared.observability.metrics",
                    // The health probe routes (dockerfiles-and-local-compose decision 4): exact.
                    "com.confia.shared.observability.health",
                    // The delay materializer and its properties: the bounded semaphore a
                    // login-like endpoint takes a permit from before its use case runs.
                    // Administrative only, and exact like every entry.
                    "com.confia.shared.web.delay",
                    // The HTTP edge of idempotency: the interceptor that validates the
                    // Idempotency-Key header and the handler that runs a use case under it.
                    // Administrative only, and exact like every entry.
                    "com.confia.shared.web.idempotency",
                    // The permission list and the decider of the administrative chain
                    // (rbac-permission-matrix-and-audit-integration D18). Exact like every entry.
                    "com.confia.shared.web.authorization",
                    // The identity module as the three packages its beans come from: the use
                    // cases, the adapters, and the named-interface package of its configuration.
                    // Each entry is exact because the non-vacuity check compares by equality.
                    "com.confia.identity.application", "com.confia.identity.infrastructure",
                    "com.confia.identity.infrastructure.wiring",
                    // The second-factor policy of production, MfaPolicy.STAFF, is a bean of the
                    // domain package (rbac-permission-matrix-and-audit-integration D14, D18).
                    // Administrative only; the portal forbids com.confia.identity and the worker
                    // registers no identity bean. Exact like every entry.
                    "com.confia.identity.domain",
                    // The web layer of identity (session-tokens-and-web-layer, task 5.2): the
                    // controller of the current session and the named-interface package of the
                    // configuration that registers it. Administrative only, each exact.
                    "com.confia.identity.web", "com.confia.identity.web.wiring",
                    // The organization module as the packages its beans come from: the adapter that
                    // resolves the current institution from the token and the jOOQ adapters of the
                    // academic structure, the named-interface package of its configuration, the use
                    // cases of the structure, its controllers and the named-interface package of the
                    // configuration that registers them (docs/cortes/organization-academic-structure.md).
                    // Administrative only (a staff token), and each entry exact like every other.
                    "com.confia.organization.infrastructure",
                    "com.confia.organization.infrastructure.wiring",
                    "com.confia.organization.application", "com.confia.organization.web",
                    "com.confia.organization.web.wiring",
                    // The students module as the packages its beans come from: the jOOQ adapter and
                    // the protector of the national identity document, the named-interface package of
                    // its configuration, the use case of the registry, its controller and the
                    // named-interface package of the configuration that registers it
                    // (docs/cortes/students-registry.md). Administrative only, each exact.
                    "com.confia.students.infrastructure", "com.confia.students.infrastructure.wiring",
                    "com.confia.students.application", "com.confia.students.web",
                    "com.confia.students.web.wiring",
                    // The guardians module as the packages its beans come from: the jOOQ adapters and the
                    // protector of the document and the RTN, the named-interface package of its configuration, its
                    // two use cases, its controllers and the named-interface package of the configuration that
                    // registers them (docs/cortes/guardians-registry.md). Administrative only, each exact.
                    "com.confia.guardians.infrastructure", "com.confia.guardians.infrastructure.wiring",
                    "com.confia.guardians.application", "com.confia.guardians.web",
                    "com.confia.guardians.web.wiring",
                    // The imports module as the packages its beans come from: the jOOQ adapter of the batches, the
                    // named-interface package of its configuration, its use case, its controller and the
                    // named-interface package of the configuration that registers it
                    // (docs/cortes/imports-students.md). Administrative only, each exact.
                    "com.confia.imports.infrastructure", "com.confia.imports.infrastructure.wiring",
                    "com.confia.imports.application", "com.confia.imports.web",
                    "com.confia.imports.web.wiring",
                    // The catalog module as the packages its beans come from: the jOOQ adapter of the payment
                    // concepts, the named-interface package of its configuration, its use case, its controller and
                    // the named-interface package of the configuration that registers it
                    // (docs/cortes/catalog-payment-concepts.md). Administrative only, each exact.
                    "com.confia.catalog.infrastructure", "com.confia.catalog.infrastructure.wiring",
                    "com.confia.catalog.application", "com.confia.catalog.web",
                    "com.confia.catalog.web.wiring",
                    // The charges module (docs/cortes/charges-plans.md): the jOOQ adapters of the plans, the
                    // named-interface package of its configuration, its use case, its controller and the
                    // named-interface package of the configuration that registers it. Administrative only, each exact.
                    "com.confia.charges.infrastructure", "com.confia.charges.infrastructure.wiring",
                    "com.confia.charges.application", "com.confia.charges.web",
                    "com.confia.charges.web.wiring",
                    // The cashbox module (docs/cortes/cashbox-sessions.md): its jOOQ adapters, the named-interface
                    // package of its configuration, its use cases, its controller and the named-interface package of
                    // the configuration that registers it. Administrative only, each exact.
                    "com.confia.cashbox.infrastructure", "com.confia.cashbox.infrastructure.wiring",
                    "com.confia.cashbox.application", "com.confia.cashbox.web", "com.confia.cashbox.web.wiring",
                    // The payments module (docs/cortes/payments-register.md): the same five packages. Administrative only.
                    "com.confia.payments.infrastructure", "com.confia.payments.infrastructure.wiring",
                    "com.confia.payments.application", "com.confia.payments.web", "com.confia.payments.web.wiring",
                    // The scholarships module (docs/cortes/scholarships-awards.md): the same five packages. Administrative only.
                    "com.confia.scholarships.infrastructure", "com.confia.scholarships.infrastructure.wiring",
                    "com.confia.scholarships.application", "com.confia.scholarships.web", "com.confia.scholarships.web.wiring",
                    // The ledger module (docs/cortes/ledger-core.md): its jOOQ adapter, the named-interface package
                    // of its configuration and its application services, and from the chart-of-accounts cut
                    // (docs/cortes/ledger-chart-of-accounts.md) its controller and the named-interface package of the
                    // configuration that registers it. Administrative only, each exact.
                    "com.confia.ledger.infrastructure", "com.confia.ledger.infrastructure.wiring",
                    "com.confia.ledger.application", "com.confia.ledger.web", "com.confia.ledger.web.wiring",
                    // The invoicing module (docs/cortes/invoicing-cai-ranges.md): the jOOQ adapter of the CAI ranges, the
                    // named-interface package of its configuration, its use case, its controller and the named-interface
                    // package of the configuration that registers it. Administrative only, each exact.
                    "com.confia.invoicing.infrastructure", "com.confia.invoicing.infrastructure.wiring",
                    "com.confia.invoicing.application", "com.confia.invoicing.web",
                    "com.confia.invoicing.web.wiring",
                    // The collections module (docs/cortes/collections-dunning-rules.md): the jOOQ adapter of the late-fee
                    // rules and the adapters over the public APIs of payments and scholarships, the named-interface package
                    // of its configuration, its use cases, its controller and the named-interface package of the
                    // configuration that registers it. Administrative only, each exact.
                    "com.confia.collections.infrastructure", "com.confia.collections.infrastructure.wiring",
                    "com.confia.collections.application", "com.confia.collections.web",
                    "com.confia.collections.web.wiring"),
            Map.of("com.confia.bootstrap.portal", OTHER_ENTRY_POINT,
                    "com.confia.bootstrap.worker", OTHER_ENTRY_POINT,
                    SCHEDULER_PACKAGE, SCHEDULER_REASON));

    static final ProcessBeanPolicy PORTAL = new ProcessBeanPolicy("portal",
            "com.confia.bootstrap.portal",
            Set.of("com.confia.bootstrap.portal", "com.confia.shared.web.openapi",
                    "com.confia.shared.logging",
                    "com.confia.shared.web.edge", "com.confia.shared.web.request",
                    "com.confia.shared.web.problem",
                    // The portal's first data access (background-jobs-with-db-scheduler decision
                    // 14, D-N1): the transactional component with its one proxy, and the job
                    // scheduling client with its serializer. Nothing else of the administrative
                    // wiring comes with them: no jOOQ context, no repository, no business module.
                    // Each is exact and contributes a bean.
                    "com.confia.shared.security", "com.confia.shared.jobs.infrastructure",
                    "com.confia.shared.jobs.infrastructure.wiring",
                    // The health probe routes (dockerfiles-and-local-compose decision 4): exact.
                    "com.confia.shared.observability.health"),
            forbidden("com.confia.bootstrap.admin", OTHER_ENTRY_POINT,
                    "com.confia.bootstrap.worker", OTHER_ENTRY_POINT,
                    "com.confia.invoicing", ADMIN_MODULE,
                    "com.confia.collections", ADMIN_MODULE,
                    "com.confia.cashbox", ADMIN_MODULE,
                    "com.confia.reconciliation", ADMIN_MODULE,
                    "com.confia.shared.platform", ADMIN_WIRING,
                    // Holds while identity serves staff only. The change that introduces the
                    // guardian subdomain (ADR-0003) narrows this to the staff sub-package, with
                    // the edit visible in its pull request.
                    "com.confia.identity", "staff-only module while identity has no guardian "
                            + "subdomain (ADR-0003)",
                    "com.confia.students", ADMIN_MODULE,
                    "com.confia.guardians", ADMIN_MODULE,
                    "com.confia.imports", ADMIN_MODULE,
                    "com.confia.catalog", ADMIN_MODULE,
                    "com.confia.charges", ADMIN_MODULE,
                    "com.confia.ledger", ADMIN_MODULE,
                    SCHEDULER_PACKAGE, SCHEDULER_REASON,
                    TOKEN_PACKAGE, ADMIN_SIGNING_KEYS,
                    CSRF_PACKAGE, CSRF_REASON,
                    SESSION_PACKAGE, SESSION_COOKIE_REASON,
                    // The adapter reads the institution of a staff token, which the portal never
                    // verifies (decision 6 of session-tokens-and-web-layer).
                    "com.confia.organization", STAFF_INSTITUTION,
                    // The permission decision belongs to the administrative chain alone
                    // (rbac-permission-matrix-and-audit-integration D18, scenarios AZ39, BI129).
                    "com.confia.shared.web.authorization", ADMIN_AUTHORIZATION));

    static final ProcessBeanPolicy WORKER = new ProcessBeanPolicy("worker",
            "com.confia.bootstrap.worker",
            Set.of("com.confia.bootstrap.worker", "com.confia.shared.logging",
                    // The worker's own data access (background-jobs-with-db-scheduler decision 12):
                    // the transactional component and its proxy, the plain audit writer, and the
                    // configuration that declares them. Each is exact and contributes a bean.
                    "com.confia.shared.security", "com.confia.shared.infrastructure",
                    "com.confia.shared.jobs.infrastructure.wiring",
                    // The shared jobs of the worker (decision 12): the configuration that declares
                    // the idempotency store, its purge and the recurring job (exact, like every entry).
                    "com.confia.shared.infrastructure.wiring",
                    // The audit-chain verifier and its two cadences (decision 19): the serializer, the
                    // verifier and the jobs are beans of this package (exact, like every entry).
                    "com.confia.shared.audit",
                    // The observation of the queue (decision 20, scenario BI113): the reader's port, the log
                    // adapter and the recurring job that publishes the state (exact, like every entry). The
                    // metrics of the administrative edge, shared.observability.metrics, stay out of the worker.
                    "com.confia.shared.observability.queue",
                    // The worker's executor and the institutions it acts on (decision 12).
                    "com.confia.shared.jobs.infrastructure",
                    // The job definition a module registers is a bean of the port package itself:
                    // the one-time job of the password-reset issuance (exact, like every entry).
                    "com.confia.shared.jobs",
                    // The identity module's password-reset issuance (decision 18): the use case and
                    // the handler, the two repositories and the sender that fails explicitly, and
                    // the configuration that declares them. No master key, no pepper, no request
                    // origin. Each is exact and contributes a bean.
                    "com.confia.identity.application", "com.confia.identity.infrastructure",
                    "com.confia.identity.infrastructure.wiring",
                    // The accrual of charges (docs/cortes/charges-accrual.md, ADR-0016), the only job that writes to
                    // the ledger. A DELIBERATE change of this policy: until now charges and ledger were administrative
                    // only. The worker holds the use case, the handler and the adapters of charges, the ledger it posts
                    // through, and only the read-only directories (organization, students, catalog) the job consumes. The
                    // controllers, the use cases of the registries and the adapters that hold a key or read a staff token
                    // stay forbidden below. Each entry is exact and contributes a bean.
                    "com.confia.charges.application", "com.confia.charges.infrastructure",
                    "com.confia.charges.infrastructure.wiring",
                    "com.confia.ledger.application", "com.confia.ledger.infrastructure",
                    "com.confia.ledger.infrastructure.wiring",
                    "com.confia.organization.infrastructure", "com.confia.organization.infrastructure.wiring",
                    "com.confia.students.infrastructure", "com.confia.students.infrastructure.wiring",
                    "com.confia.catalog.infrastructure", "com.confia.catalog.infrastructure.wiring",
                    // The approved awards the accrual applies (docs/cortes/scholarships-awards.md): the read-only
                    // AwardBenefits and its adapter, and nothing of the writes, the use cases or the web of the
                    // scholarships. Each entry is exact and contributes a bean.
                    "com.confia.scholarships.application", "com.confia.scholarships.infrastructure",
                    "com.confia.scholarships.infrastructure.wiring"),
            forbidden("com.confia.bootstrap.admin", OTHER_ENTRY_POINT,
                    "com.confia.bootstrap.portal", OTHER_ENTRY_POINT,
                    "com.confia.shared.crypto", WORKER_NO_COLUMN_KEY,
                    // The whole web package: the OpenAPI surface and every part of the edge.
                    "com.confia.shared.web", WEB_EDGE,
                    "com.confia.shared.platform", ADMIN_WIRING,
                    "org.springframework.security", SPRING_SECURITY,
                    "org.springframework.boot.security", SPRING_SECURITY,
                    TOKEN_PACKAGE, ADMIN_SIGNING_KEYS,
                    CSRF_PACKAGE, CSRF_REASON,
                    SESSION_PACKAGE, SESSION_COOKIE_REASON,
                    // Narrowed on purpose for the accrual job: the worker may hold the read-only directories and the
                    // adapters of these modules, never their use cases, their controllers or their web wiring.
                    "com.confia.organization.application", STAFF_INSTITUTION,
                    "com.confia.organization.web", STAFF_INSTITUTION,
                    "com.confia.students.application", ADMIN_MODULE,
                    "com.confia.students.web", ADMIN_MODULE,
                    "com.confia.guardians", ADMIN_MODULE,
                    "com.confia.imports", ADMIN_MODULE,
                    "com.confia.catalog.application", ADMIN_MODULE,
                    "com.confia.catalog.web", ADMIN_MODULE,
                    "com.confia.charges.web", ADMIN_MODULE,
                    "com.confia.cashbox.web", ADMIN_MODULE,
                    "com.confia.payments.web", ADMIN_MODULE,
                    "com.confia.scholarships.web", ADMIN_MODULE,
                    "com.confia.ledger.web", ADMIN_MODULE,
                    "com.confia.invoicing", ADMIN_MODULE,
                    "com.confia.collections", ADMIN_MODULE,
                    "com.confia.shared.observability.health",
                    "the worker serves no route; its health is a heartbeat file (WE100)"));

    /**
     * The migrate process (dockerfiles-and-local-compose design.md decision 2): a closed context of
     * the DataSource and Flyway. It is not part of {@link #all()} because it never returns a live
     * context; {@code MigrateContextIsolationTest} checks it against the context its builder makes.
     */
    static final ProcessBeanPolicy MIGRATE = new ProcessBeanPolicy("migrate",
            "com.confia.bootstrap.migrate",
            // The sensitive log guard the initializer of every entry point installs (exact, like
            // every entry); the design listed only the entry package, but the guard is a bean.
            Set.of("com.confia.bootstrap.migrate", "com.confia.shared.logging"),
            Map.of(SCHEDULER_PACKAGE, SCHEDULER_REASON,
                    "org.springframework.security", SPRING_SECURITY,
                    "com.confia.shared.web", WEB_EDGE));

    /** A forbidden-package map from key, reason pairs: {@code Map.of} stops at ten entries. */
    private static Map<String, String> forbidden(String... pairs) {
        Map<String, String> map = new java.util.LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            map.put(pairs[i], pairs[i + 1]);
        }
        return Map.copyOf(map);
    }

    static Stream<ProcessBeanPolicy> all() {
        return Stream.of(ADMIN, PORTAL, WORKER);
    }

    /** Whether {@code packageName} equals {@code candidate} or sits below it. */
    static boolean matches(String packageName, String candidate) {
        return packageName.equals(candidate) || packageName.startsWith(candidate + ".");
    }

    @Override
    public String toString() {
        return process;
    }
}
