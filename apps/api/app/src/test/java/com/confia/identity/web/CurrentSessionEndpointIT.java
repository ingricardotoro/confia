package com.confia.identity.web;

import static com.confia.shared.web.harness.ProblemAssertions.assertProblem;
import static org.assertj.core.api.Assertions.assertThat;

import com.confia.bootstrap.AdminProcessLauncher;
import com.confia.identity.domain.LoginIdentifier;
import com.confia.identity.domain.PlainPassword;
import com.confia.identity.domain.StaffAccountId;
import com.confia.identity.domain.StaffRole;
import com.confia.identity.domain.UserAgentFingerprint;
import com.confia.identity.infrastructure.Argon2Pepper;
import com.confia.identity.infrastructure.Argon2Profile;
import com.confia.identity.infrastructure.BouncyCastleArgon2PasswordHasher;
import com.confia.kernel.InstitutionId;
import com.confia.kernel.Permission;
import com.confia.shared.infrastructure.JooqAuditLogReader;
import com.confia.shared.security.AuthenticationMethod;
import com.confia.shared.security.SecurityContext;
import com.confia.shared.security.token.AccessToken;
import com.confia.shared.security.token.AccessTokenIssuer;
import com.confia.shared.security.token.CompactJws;
import com.confia.shared.security.token.MfaPurpose;
import com.confia.shared.security.token.SigningKey;
import com.confia.shared.security.token.SigningKeyRing;
import com.confia.shared.web.harness.HarnessProcess;
import com.confia.support.CommittingPostgresIntegrationTest;
import com.confia.support.SharedPostgresContainer;
import com.confia.support.StaffRoleFixtures;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * {@code GET /api/v1/auth/sessions/current} on the real administrative process, started through the
 * production launcher against a real PostgreSQL with the least-privilege role of the application
 * (session-tokens-and-web-layer design.md decisions 5, 7 and 13; scenarios I129 to I134, WE29, and
 * the HTTP half of OR05 and OR10 that task 2.2 could only prove in a unit). Every token is made
 * by the production issuer with a key pair generated for the run, which the process is started
 * with, and every family is seeded with SQL so the window of a scenario is exactly the one it names.
 */
class CurrentSessionEndpointIT extends CommittingPostgresIntegrationTest {

    private static final String ROUTE = "/api/v1/auth/sessions/current";
    private static final String ANA = "ana.martinez@colegio.edu.hn";
    private static final BouncyCastleArgon2PasswordHasher HASHER = new BouncyCastleArgon2PasswordHasher(
            Argon2Profile.floor(),
            Argon2Pepper.fromBase64(Base64.getEncoder().encodeToString(new byte[32])));
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    private static KeyPair keys;
    private static CompactJws jws;
    private static ConfigurableApplicationContext process;
    private static int port;

    private final InstitutionId institution = new InstitutionId(UUID.randomUUID());
    private final InstitutionId otherInstitution = new InstitutionId(UUID.randomUUID());

    @BeforeAll
    static void startTheProcess() throws NoSuchAlgorithmException {
        keys = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        jws = new CompactJws(SigningKeyRing.of(SigningKey.signing(
                AdminProcessLauncher.signingKid(), keys.getPublic(), keys.getPrivate())));
        process = AdminProcessLauncher.launch(SharedPostgresContainer.jdbcUrl(),
                "confia_admin_app", TEST_PASSWORD, keys);
        port = ((WebServerApplicationContext) process).getWebServer().getPort();
    }

    @AfterAll
    static void stopTheProcess() {
        process.close();
    }

    // --- seeding ---

    private static SecurityContext contextOf(InstitutionId of) {
        return new SecurityContext("", "system", of.value().toString(), UUID.randomUUID().toString());
    }

    private StaffAccountId seedAccount(InstitutionId of, String email) {
        StaffAccountId account = new StaffAccountId(UUID.randomUUID());
        String hash = HASHER.hash(PlainPassword.of("Cafetal de Copán 2026")).value();
        transactionRunner().execute(contextOf(of), () -> dsl.execute("""
                insert into identity_staff_account
                    (institution_id, id, email, password_hash)
                values (?, ?, ?, ?)
                """, of.value(), account.value(), LoginIdentifier.of(email).value(), hash));
        return account;
    }

    private UUID seedFamily(InstitutionId of, StaffAccountId account, boolean secondFactor,
            Instant createdAt, Instant lastUsedAt, Instant absoluteEnd, Instant revokedAt) {
        UUID family = UUID.randomUUID();
        transactionRunner().execute(contextOf(of), () -> dsl.execute("""
                insert into identity_refresh_token_family
                    (institution_id, id, account_id, second_factor_verified, user_agent_fingerprint,
                     created_at, last_used_at, absolute_expires_at, revoked_at, revoked_reason)
                values (?, ?, ?, ?, ?, cast(? as timestamptz), cast(? as timestamptz),
                        cast(? as timestamptz), cast(? as timestamptz), ?)
                """, of.value(), family, account.value(), secondFactor,
                UserAgentFingerprint.of("agente-uno").value(), createdAt.toString(),
                lastUsedAt.toString(), absoluteEnd.toString(),
                revokedAt == null ? null : revokedAt.toString(),
                revokedAt == null ? null : "password_change"));
        return family;
    }

    /** A family created five minutes ago and last used then: idle thirty minutes after that. */
    private UUID seedLiveFamily(InstitutionId of, StaffAccountId account, boolean secondFactor) {
        Instant created = now().minus(Duration.ofMinutes(5));
        return seedFamily(of, account, secondFactor, created, created,
                created.plus(Duration.ofHours(12)), null);
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.SECONDS);
    }

    private static AccessToken accessToken(StaffAccountId account, InstitutionId tenant,
            UUID session, Set<AuthenticationMethod> methods, Instant issuedAt) {
        return new AccessTokenIssuer(jws, Clock.fixed(issuedAt, java.time.ZoneOffset.UTC))
                .issueAccess(account.value(), tenant.value(), session, methods);
    }

    private static HttpResponse<String> get(String path, String... headers) {
        return send("GET", path, headers);
    }

    private static HttpResponse<String> send(String method, String path, String... headers) {
        HttpRequest.Builder request = HttpRequest
                .newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(30))
                .method(method, HttpRequest.BodyPublishers.noBody());
        for (int i = 0; i < headers.length; i += 2) {
            request.header(headers[i], headers[i + 1]);
        }
        try {
            return HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static HttpResponse<String> current(String token) {
        return get(ROUTE, "Authorization", "Bearer " + token);
    }

    private static String everythingOf(HttpResponse<String> response) {
        return response.body() + " " + response.headers().map();
    }

    // --- permissions of the session (identity-session-permissions) ---

    private void assignRole(StaffAccountId account, String roleCode) throws SQLException {
        try (Connection connection = StaffRoleFixtures.ownerTransaction(institution.value())) {
            StaffRoleFixtures.assign(connection, institution.value(), account.value(), roleCode);
            connection.commit();
        }
    }

    private void changeRole(StaffAccountId account, String roleCode) throws SQLException {
        try (Connection connection = StaffRoleFixtures.ownerTransaction(institution.value());
                PreparedStatement update = connection.prepareStatement("""
                        update identity_staff_account_role set role_code = ?
                        where institution_id = ? and account_id = ?
                        """)) {
            update.setString(1, roleCode);
            update.setObject(2, institution.value());
            update.setObject(3, account.value());
            assertThat(update.executeUpdate()).isEqualTo(1);
            connection.commit();
        }
    }

    /** The permissions the session lists, read with a token that proved both factors. */
    private List<String> permissionsOf(StaffAccountId account, UUID family) {
        return permissionsOf(account, family,
                Set.of(AuthenticationMethod.PASSWORD, AuthenticationMethod.ONE_TIME_PASSWORD));
    }

    private List<String> permissionsOf(StaffAccountId account, UUID family,
            Set<AuthenticationMethod> methods) {
        JsonNode body = HarnessProcess.json(current(accessToken(account, institution, family,
                methods, now()).compact()));
        List<String> codes = new ArrayList<>();
        body.get("permissions").forEach(code -> codes.add(code.asString()));
        return codes;
    }

    private record ExpectedRole(String role, List<String> has, List<String> hasNot) {
    }

    /** Each role against its row of docs/03 section 5.2, written here and not read from the matrix. */
    @Test
    void eachOfTheSixRolesGetsItsOwnSortedPermissionsAsInTheMatrixOfTheSecurityDocument()
            throws SQLException {
        List<ExpectedRole> matrix = List.of(
                new ExpectedRole("super_admin", List.of("cashbox:approve", "charges:void",
                        "audit:read", "invoicing:void", "invoicing:configure", "invoicing:approve-configuration",
                        "collections:configure"),
                        List.of("invoicing:request-void")),
                new ExpectedRole("administrator", List.of("cashbox:approve", "cashbox:read",
                        "charges:void", "settings:update", "collections:configure"), List.of("cashbox:create",
                        "payments:create", "audit:export", "invoicing:configure",
                        "invoicing:approve-configuration")),
                new ExpectedRole("cashier", List.of("cashbox:create", "cashbox:read",
                        "payments:create", "invoicing:request-void"), List.of("cashbox:approve",
                        "charges:void", "invoicing:void", "payments:void", "invoicing:configure",
                        "invoicing:approve-configuration", "collections:configure")),
                new ExpectedRole("accounting", List.of("invoicing:void", "invoicing:approve",
                        "reconciliation:approve", "payments:void", "invoicing:configure"), List.of("cashbox:create",
                        "cashbox:approve", "charges:void", "invoicing:approve-configuration", "collections:configure")),
                new ExpectedRole("auditor", List.of("audit:read", "audit:export", "ledger:read"),
                        List.of("cashbox:create", "cashbox:approve", "charges:void",
                                "payments:create", "settings:update")),
                new ExpectedRole("academic_coordinator", List.of("students:update",
                        "documents:approve"), List.of("cashbox:read", "cashbox:approve",
                        "payments:create", "charges:void")));
        assertThat(matrix.stream().map(ExpectedRole::role)).containsExactlyInAnyOrderElementsOf(
                Arrays.stream(StaffRole.values()).map(StaffRole::code).toList());

        for (ExpectedRole expected : matrix) {
            StaffAccountId account = seedAccount(institution, expected.role() + "@colegio.edu.hn");
            assignRole(account, expected.role());
            UUID family = seedLiveFamily(institution, account, true);

            List<String> permissions = permissionsOf(account, family);

            assertThat(permissions).as(expected.role()).isSorted().doesNotHaveDuplicates()
                    .containsAll(expected.has()).doesNotContainAnyElementsOf(expected.hasNot());
            assertThat(permissions).as(expected.role() + " is exactly its role")
                    .isEqualTo(StaffRole.ofCode(expected.role()).orElseThrow().permissions().stream()
                            .map(Permission::code).sorted().toList());
        }
    }

    @Test
    void anAccountWithoutAnAssignedRoleGetsAnEmptyList() {
        StaffAccountId ana = seedAccount(institution, ANA);
        UUID family = seedLiveFamily(institution, ana, false);

        HttpResponse<String> response = current(accessToken(ana, institution, family,
                Set.of(AuthenticationMethod.PASSWORD, AuthenticationMethod.ONE_TIME_PASSWORD),
                now()).compact());

        assertThat(response.statusCode()).isEqualTo(200);
        JsonNode permissions = HarnessProcess.json(response).get("permissions");
        assertThat(permissions.isArray()).isTrue();
        assertThat(permissions.size()).isZero();
    }

    /**
     * The permission decider refuses every permissioned request of a session that has not proved the
     * second factor, so the list of that session is empty: it never offers what the server denies.
     */
    @Test
    void aSessionWithoutTheSecondFactorGetsAnEmptyListWhateverItsRole() throws SQLException {
        StaffAccountId ana = seedAccount(institution, ANA);
        assignRole(ana, "cashier");
        UUID family = seedLiveFamily(institution, ana, true);

        assertThat(permissionsOf(ana, family, Set.of(AuthenticationMethod.PASSWORD))).isEmpty();
        assertThat(permissionsOf(ana, family)).contains("cashbox:create");
    }

    @Test
    void aChangeOfRoleBetweenTwoReadsIsReflectedByTheSecondOne() throws SQLException {
        StaffAccountId ana = seedAccount(institution, ANA);
        assignRole(ana, "cashier");
        UUID family = seedLiveFamily(institution, ana, true);

        List<String> first = permissionsOf(ana, family);
        changeRole(ana, "auditor");
        List<String> second = permissionsOf(ana, family);

        assertThat(first).contains("cashbox:create");
        assertThat(second).doesNotContain("cashbox:create").contains("audit:read");
    }

    @Test
    void theRoleOfAnotherInstitutionNeverReachesTheList() throws SQLException {
        StaffAccountId ana = seedAccount(institution, ANA);
        UUID family = seedLiveFamily(institution, ana, true);
        try (Connection connection = StaffRoleFixtures.ownerTransaction(otherInstitution.value())) {
            StaffRoleFixtures.insertAccount(connection, otherInstitution.value(), ana.value());
            StaffRoleFixtures.assign(connection, otherInstitution.value(), ana.value(), "super_admin");
            connection.commit();
        }

        assertThat(permissionsOf(ana, family)).isEmpty();
    }

    // --- I129 and I130 ---

    @Test
    void aValidTokenOfALiveSessionAnswers200WithTheExactSessionAndNothingMore() {
        StaffAccountId ana = seedAccount(institution, ANA);
        Instant created = now().minus(Duration.ofMinutes(5));
        Instant lastUsed = now().minus(Duration.ofMinutes(2));
        Instant absoluteEnd = created.plus(Duration.ofHours(12));
        UUID family = seedFamily(institution, ana, true, created, lastUsed, absoluteEnd, null);
        AccessToken token = accessToken(ana, institution, family,
                Set.of(AuthenticationMethod.PASSWORD, AuthenticationMethod.ONE_TIME_PASSWORD),
                now());

        HttpResponse<String> response = current(token.compact());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).startsWith("application/json"));
        assertThat(response.headers().firstValue("Set-Cookie"))
                .as("the answer of the current session sets no cookie (WE65)").isEmpty();
        assertThat(response.headers().allValues("Cache-Control")).containsExactly("no-store");
        JsonNode body = HarnessProcess.json(response);
        List<String> fields = new ArrayList<>();
        body.propertyNames().forEach(fields::add);
        assertThat(fields).as("the closed list of eight fields, in this order").containsExactly(
                "sessionId", "accountId", "institutionId", "authenticationMethods",
                "accessTokenExpiresAt", "sessionExpiresAt", "idleExpiresAt", "permissions");
        assertThat(body.get("sessionId").asString()).isEqualTo(family.toString());
        assertThat(body.get("accountId").asString()).isEqualTo(ana.value().toString());
        assertThat(body.get("institutionId").asString()).isEqualTo(institution.value().toString());
        assertThat(body.get("authenticationMethods").toString()).isEqualTo("[\"pwd\",\"otp\"]");
        assertThat(Instant.parse(body.get("accessTokenExpiresAt").asString()))
                .isEqualTo(token.expiresAt());
        assertThat(body.get("sessionExpiresAt").asString()).isEqualTo(absoluteEnd.toString());
        assertThat(body.get("idleExpiresAt").asString())
                .isEqualTo(lastUsed.plus(Duration.ofMinutes(30)).toString());
    }

    @Test
    void aPasswordOnlySessionListsOnlyThePasswordMethod() {
        StaffAccountId ana = seedAccount(institution, ANA);
        UUID family = seedLiveFamily(institution, ana, false);

        HttpResponse<String> response = current(accessToken(ana, institution, family,
                Set.of(AuthenticationMethod.PASSWORD), now()).compact());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(HarnessProcess.json(response).get("authenticationMethods").toString())
                .isEqualTo("[\"pwd\"]");
    }

    @Test
    void noPersonalDatumReachesTheBodyOrTheHeaders() {
        StaffAccountId ana = seedAccount(institution, ANA);
        UUID family = seedLiveFamily(institution, ana, false);

        HttpResponse<String> response = current(accessToken(ana, institution, family,
                Set.of(AuthenticationMethod.PASSWORD), now()).compact());

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(everythingOf(response)).doesNotContainIgnoringCase("ana.martinez")
                .doesNotContainIgnoringCase("colegio.edu.hn").doesNotContain("email")
                .doesNotContain("password").doesNotContain("Authorization");
    }

    // --- I131 and I132 ---

    @Test
    void noCredentialAnswers401AuthenticationRequiredWithTheBearerChallenge() {
        HttpResponse<String> response = get(ROUTE);

        assertProblem(response, 401, "authentication-required");
        assertThat(response.headers().allValues("WWW-Authenticate")).containsExactly("Bearer");
    }

    @Test
    void anExpiredAnAlteredAndARestrictedTokenAnswer401WithTheirOwnCode() {
        StaffAccountId ana = seedAccount(institution, ANA);
        UUID family = seedLiveFamily(institution, ana, false);
        Set<AuthenticationMethod> password = Set.of(AuthenticationMethod.PASSWORD);

        HttpResponse<String> expired = current(accessToken(ana, institution, family, password,
                now().minus(Duration.ofMinutes(11))).compact());
        HttpResponse<String> altered = current(withAlteredSignature(accessToken(ana, institution,
                family, password, now()).compact()));
        HttpResponse<String> restricted = current(new AccessTokenIssuer(jws, Clock.systemUTC())
                .issueMfa(ana.value(), institution.value(), MfaPurpose.MFA_VERIFY).compact());

        assertProblem(expired, 401, "token-expired");
        assertProblem(altered, 401, "token-invalid");
        assertProblem(restricted, 401, "token-invalid");
        assertThat(expired.headers().allValues("WWW-Authenticate"))
                .containsExactly("Bearer error=\"invalid_token\"");
        assertThat(altered.headers().allValues("WWW-Authenticate"))
                .containsExactly("Bearer error=\"invalid_token\"");
        assertThat(restricted.headers().allValues("WWW-Authenticate"))
                .containsExactly("Bearer error=\"invalid_token\"");
    }

    private static String withAlteredSignature(String compact) {
        int signatureStart = compact.lastIndexOf('.') + 1;
        int position = signatureStart + 10;
        char replaced = compact.charAt(position) == 'A' ? 'B' : 'A';
        return compact.substring(0, position) + replaced + compact.substring(position + 1);
    }

    // --- I133 ---

    @Test
    void aRevokedAndAnUnknownSessionWithAnUnexpiredTokenAreIdenticalToAnAlteredToken() {
        StaffAccountId ana = seedAccount(institution, ANA);
        Instant created = now().minus(Duration.ofMinutes(5));
        UUID revoked = seedFamily(institution, ana, false, created, created,
                created.plus(Duration.ofHours(12)), now().minus(Duration.ofMinutes(1)));
        Set<AuthenticationMethod> password = Set.of(AuthenticationMethod.PASSWORD);

        HttpResponse<String> revokedResponse = current(
                accessToken(ana, institution, revoked, password, now()).compact());
        HttpResponse<String> unknownResponse = current(
                accessToken(ana, institution, UUID.randomUUID(), password, now()).compact());
        HttpResponse<String> alteredResponse = current(withAlteredSignature(
                accessToken(ana, institution, revoked, password, now()).compact()));

        JsonNode revokedBody = assertProblem(revokedResponse, 401, "token-invalid");
        JsonNode unknownBody = assertProblem(unknownResponse, 401, "token-invalid");
        JsonNode alteredBody = assertProblem(alteredResponse, 401, "token-invalid");
        assertThat(withoutTrace(revokedBody)).isEqualTo(withoutTrace(unknownBody))
                .isEqualTo(withoutTrace(alteredBody));
        assertThat(revokedResponse.headers().allValues("WWW-Authenticate"))
                .isEqualTo(unknownResponse.headers().allValues("WWW-Authenticate"))
                .isEqualTo(alteredResponse.headers().allValues("WWW-Authenticate"));
    }

    @Test
    void anIdleAnAbsolutelyExpiredAndAForeignAccountSessionDoNotOpenTheRoute() {
        StaffAccountId ana = seedAccount(institution, ANA);
        StaffAccountId luis = seedAccount(institution, "luis.perez@colegio.edu.hn");
        Instant old = now().minus(Duration.ofMinutes(45));
        UUID idle = seedFamily(institution, ana, false, old, old, old.plus(Duration.ofHours(12)),
                null);
        UUID ended = seedFamily(institution, ana, false, now().minus(Duration.ofHours(13)),
                now().minus(Duration.ofMinutes(1)), now().minus(Duration.ofMinutes(10)), null);
        UUID anasFamily = seedLiveFamily(institution, ana, false);
        Set<AuthenticationMethod> password = Set.of(AuthenticationMethod.PASSWORD);

        assertProblem(current(accessToken(ana, institution, idle, password, now()).compact()),
                401, "token-invalid");
        assertProblem(current(accessToken(ana, institution, ended, password, now()).compact()),
                401, "token-invalid");
        assertProblem(current(accessToken(luis, institution, anasFamily, password, now())
                .compact()), 401, "token-invalid");
        assertThat(current(accessToken(ana, institution, anasFamily, password, now()).compact())
                .statusCode()).as("non-vacuous: the live family of Ana opens it").isEqualTo(200);
    }

    private static JsonNode withoutTrace(JsonNode problem) {
        ObjectNode copy = ((ObjectNode) problem).deepCopy();
        copy.remove("traceId");
        copy.remove("instance");
        return copy;
    }

    // --- OR05 and OR10, over HTTP (task 2.2 proved them only in a unit) ---

    @Test
    void aTokenOfOneInstitutionWithTheSessionOfAnotherIsInvalid() {
        StaffAccountId ana = seedAccount(institution, ANA);
        StaffAccountId bea = seedAccount(otherInstitution, "bea.lopez@escuela.edu.hn");
        UUID familyOfB = seedLiveFamily(otherInstitution, bea, false);
        Set<AuthenticationMethod> password = Set.of(AuthenticationMethod.PASSWORD);

        HttpResponse<String> crossed = current(
                accessToken(bea, institution, familyOfB, password, now()).compact());
        HttpResponse<String> crossedWithTheAccountOfA = current(
                accessToken(ana, institution, familyOfB, password, now()).compact());
        HttpResponse<String> own = current(
                accessToken(bea, otherInstitution, familyOfB, password, now()).compact());

        assertProblem(crossed, 401, "token-invalid");
        assertProblem(crossedWithTheAccountOfA, 401, "token-invalid");
        assertThat(own.statusCode()).as("non-vacuous: under its own institution it opens")
                .isEqualTo(200);
    }

    @Test
    void theDatabaseContextIsTheInstitutionOfTheTokenUnderTheRealRestrictedRole() {
        StaffAccountId ana = seedAccount(institution, ANA);
        StaffAccountId bea = seedAccount(otherInstitution, "bea.lopez@escuela.edu.hn");
        UUID familyOfA = seedLiveFamily(institution, ana, false);
        UUID familyOfB = seedLiveFamily(otherInstitution, bea, false);
        Set<AuthenticationMethod> password = Set.of(AuthenticationMethod.PASSWORD);

        JsonNode forA = HarnessProcess.json(
                current(accessToken(ana, institution, familyOfA, password, now()).compact()));
        JsonNode forB = HarnessProcess.json(current(
                accessToken(bea, otherInstitution, familyOfB, password, now()).compact()));

        assertThat(new JdbcTemplate(process.getBean(DataSource.class))
                .queryForObject("select current_user", String.class))
                .as("the process connects as the least-privilege role, never as the owner")
                .isEqualTo("confia_admin_app");
        assertThat(forA.get("institutionId").asString()).isEqualTo(institution.value().toString());
        assertThat(forA.get("sessionId").asString()).isEqualTo(familyOfA.toString());
        assertThat(forB.get("institutionId").asString())
                .isEqualTo(otherInstitution.value().toString());
        assertThat(forB.get("sessionId").asString()).isEqualTo(familyOfB.toString());
    }

    // --- I134 ---

    @Test
    void tenSuccessfulReadsChangeNothingAndAuditNothing() {
        StaffAccountId ana = seedAccount(institution, ANA);
        UUID family = seedLiveFamily(institution, ana, true);
        String before = storedSessions();
        int auditBefore = auditEntries();
        AccessToken token = accessToken(ana, institution, family,
                Set.of(AuthenticationMethod.PASSWORD, AuthenticationMethod.ONE_TIME_PASSWORD),
                now());

        for (int i = 0; i < 10; i++) {
            assertThat(current(token.compact()).statusCode()).isEqualTo(200);
        }

        assertThat(storedSessions()).as("last_used_at and every row of V8 are as they were")
                .isEqualTo(before);
        assertThat(auditEntries()).as("no audit entry").isEqualTo(auditBefore);
    }

    private String storedSessions() {
        return transactionRunner().execute(contextOf(institution), () -> dsl.fetch("""
                select row_to_json(f)::text from identity_refresh_token_family f
                union all
                select row_to_json(t)::text from identity_refresh_token t
                order by 1
                """).formatCSV());
    }

    private int auditEntries() {
        return transactionRunner().execute(contextOf(institution),
                () -> new JooqAuditLogReader(dsl).pageOf(institution, 0, 500).size());
    }

    // --- WE29 ---

    @Test
    void theProductionRoutesAreExactlyTheSevenSessionRoutesTheRolesReportAndTheTwelveOfTheAcademicStructureTheFourOfTheStudentRegistryAndEveryOtherAnonymousRequestIs401() {
        List<String> expected = new java.util.ArrayList<>(List.of("POST /api/v1/auth/sessions",
                "GET /api/v1/auth/sessions/current", "POST /api/v1/auth/mfa/enrollments",
                "POST /api/v1/auth/mfa/verifications", "POST /api/v1/auth/sessions/refresh",
                "DELETE /api/v1/auth/sessions/current", "DELETE /api/v1/auth/sessions",
                "GET /api/v1/identity/roles"));
        for (String resource : List.of("academic-years", "modalities", "grades", "sections")) {
            expected.addAll(List.of("GET /api/v1/organization/" + resource,
                    "POST /api/v1/organization/" + resource,
                    "PUT /api/v1/organization/" + resource + "/{id}"));
        }
        expected.addAll(List.of("GET /api/v1/catalog/payment-concepts", "POST /api/v1/catalog/payment-concepts",
                "PUT /api/v1/catalog/payment-concepts/{id}"));
        expected.addAll(List.of("GET /api/v1/catalog/price-lists", "POST /api/v1/catalog/price-lists",
                "GET /api/v1/catalog/price-lists/{id}", "PUT /api/v1/catalog/price-lists/{id}",
                "POST /api/v1/catalog/price-lists/{id}/items"));
        expected.addAll(List.of("GET /api/v1/catalog/tax-rates", "POST /api/v1/catalog/tax-rates",
                "GET /api/v1/catalog/tax-rates/{id}", "PUT /api/v1/catalog/tax-rates/{id}",
                "POST /api/v1/catalog/tax-rates/{id}/periods"));
        expected.addAll(List.of("GET /api/v1/charges/plans", "POST /api/v1/charges/plans",
                "GET /api/v1/charges/plans/{id}", "PUT /api/v1/charges/plans/{id}",
                "POST /api/v1/charges/plans/{id}/items", "DELETE /api/v1/charges/plans/{id}/items/{itemId}",
                "GET /api/v1/charges/plans/{id}/accrual-periods", "GET /api/v1/charges/plans/{planId}/simulation",
                "POST /api/v1/charges/plans/{id}/accrual-preview",
                "POST /api/v1/charges/plans/{id}/accrual-runs", "GET /api/v1/charges/accrual-runs",
                "GET /api/v1/charges/accrual-runs/{runId}", "GET /api/v1/charges/students/{studentId}/statement",
                "GET /api/v1/charges/posting-accounts",
                "GET /api/v1/charges/students/{studentId}/charges", "POST /api/v1/charges/{chargeId}/void",
                "POST /api/v1/charges/manual-charge-requests", "GET /api/v1/charges/manual-charge-requests",
                "GET /api/v1/charges/manual-charge-requests/{id}", "POST /api/v1/charges/manual-charge-requests/{id}/approve",
                "POST /api/v1/charges/manual-charge-requests/{id}/reject",
                "POST /api/v1/charges/adjustment-requests", "GET /api/v1/charges/adjustment-requests",
                "GET /api/v1/charges/adjustment-requests/{id}", "POST /api/v1/charges/adjustment-requests/{id}/approve",
                "POST /api/v1/charges/adjustment-requests/{id}/reject",
                "GET /api/v1/charges/integrity-runs", "GET /api/v1/charges/integrity-runs/latest",
                "GET /api/v1/charges/integrity-runs/{runId}",
                "PUT /api/v1/charges/posting-accounts", "POST /api/v1/cashbox/sessions", "GET /api/v1/cashbox/sessions/current", "POST /api/v1/cashbox/sessions/{sessionId}/movements", "POST /api/v1/cashbox/sessions/{sessionId}/close", "POST /api/v1/cashbox/sessions/{sessionId}/approve", "GET /api/v1/cashbox/sessions", "GET /api/v1/cashbox/sessions/{sessionId}",
                "POST /api/v1/payments", "GET /api/v1/payments", "GET /api/v1/payments/posting-accounts", "PUT /api/v1/payments/posting-accounts", "GET /api/v1/payments/credit", "POST /api/v1/payments/credit-applications", "GET /api/v1/payments/credit-applications", "GET /api/v1/payments/credit-transfers/siblings", "POST /api/v1/payments/credit-transfers", "GET /api/v1/payments/credit-transfers", "GET /api/v1/payments/credit-transfers/{id}", "POST /api/v1/payments/credit-transfers/{id}/approve", "POST /api/v1/payments/credit-transfers/{id}/reject", "POST /api/v1/payments/credit-refunds", "GET /api/v1/payments/credit-refunds", "GET /api/v1/payments/credit-refunds/{id}", "POST /api/v1/payments/credit-refunds/{id}/approve", "POST /api/v1/payments/credit-refunds/{id}/reject", "POST /api/v1/payments/credit-refunds/{id}/cancel", "POST /api/v1/payments/credit-refunds/{id}/deliver-cash", "POST /api/v1/payments/credit-refunds/{id}/deliver-transfer", "GET /api/v1/payments/{id}", "POST /api/v1/payments/{id}/confirm", "POST /api/v1/payments/{id}/reject",
                "POST /api/v1/payments/{paymentId}/reversal-requests", "GET /api/v1/payments/reversal-requests", "GET /api/v1/payments/reversal-requests/{id}", "POST /api/v1/payments/reversal-requests/{id}/approve", "POST /api/v1/payments/reversal-requests/{id}/reject",
                "GET /api/v1/scholarships", "POST /api/v1/scholarships", "GET /api/v1/scholarships/{id}", "PUT /api/v1/scholarships/{id}", "POST /api/v1/scholarships/{id}/deactivate", "POST /api/v1/scholarships/{id}/reactivate",
                "GET /api/v1/scholarship-awards", "POST /api/v1/scholarship-awards", "GET /api/v1/scholarship-awards/{id}", "POST /api/v1/scholarship-awards/{id}/approve", "POST /api/v1/scholarship-awards/{id}/reject", "POST /api/v1/scholarship-awards/{id}/revoke",
                "GET /api/v1/scholarships/discounts", "POST /api/v1/scholarships/discounts", "GET /api/v1/scholarships/discounts/{id}", "PUT /api/v1/scholarships/discounts/{id}", "POST /api/v1/scholarships/discounts/{id}/deactivate", "POST /api/v1/scholarships/discounts/{id}/reactivate", "POST /api/v1/scholarships/discounts/{id}/approve", "POST /api/v1/scholarships/discounts/{id}/reject",
                "GET /api/v1/scholarships/discount-assignments", "POST /api/v1/scholarships/discount-assignments", "GET /api/v1/scholarships/discount-assignments/{id}", "POST /api/v1/scholarships/discount-assignments/{id}/approve", "POST /api/v1/scholarships/discount-assignments/{id}/reject", "POST /api/v1/scholarships/discount-assignments/{id}/revoke",
                "GET /api/v1/ledger/accounts", "POST /api/v1/ledger/accounts",
                "PUT /api/v1/ledger/accounts/{id}"));
        expected.addAll(List.of("GET /api/v1/students", "GET /api/v1/students/{id}", "POST /api/v1/students",
                "PUT /api/v1/students/{id}", "GET /api/v1/enrollments", "GET /api/v1/enrollments/{id}",
                "GET /api/v1/students/{studentId}/enrollments", "POST /api/v1/enrollments",
                "POST /api/v1/enrollments/{id}/transfer", "POST /api/v1/enrollments/{id}/exit", "PUT /api/v1/enrollments/{id}/booklet-number", "GET /api/v1/guardians",
                "GET /api/v1/guardians/{id}", "POST /api/v1/guardians", "PUT /api/v1/guardians/{id}",
                "GET /api/v1/guardians/{id}/consents", "POST /api/v1/guardians/{id}/consents",
                "GET /api/v1/students/{studentId}/guardians", "PUT /api/v1/students/{studentId}/guardians",
                "POST /api/v1/imports/students/simulate", "POST /api/v1/imports/students/apply",
                "POST /api/v1/imports/guardians/simulate", "POST /api/v1/imports/guardians/apply",
                "POST /api/v1/imports/guardian-links/simulate", "POST /api/v1/imports/guardian-links/apply",
                "POST /api/v1/imports/enrollments/simulate", "POST /api/v1/imports/enrollments/apply",
                "GET /api/v1/imports", "POST /api/v1/imports/reconciliations",
                "GET /api/v1/imports/reconciliations/preview", "GET /api/v1/imports/reconciliations",
                "GET /api/v1/invoicing/cai-ranges", "POST /api/v1/invoicing/cai-ranges",
                "GET /api/v1/invoicing/cai-ranges/{id}", "POST /api/v1/invoicing/cai-ranges/{id}/activation",
                "POST /api/v1/invoicing/cai-ranges/{id}/suspension",
                "GET /api/v1/invoicing/invoices", "POST /api/v1/invoicing/invoices", "GET /api/v1/invoicing/invoices/{id}",
                "POST /api/v1/invoicing/invoices/{id}/credit-notes", "GET /api/v1/invoicing/credit-notes/{id}",
                "POST /api/v1/invoicing/invoices/{id}/void-requests", "GET /api/v1/invoicing/void-requests",
                "GET /api/v1/invoicing/void-requests/{id}", "POST /api/v1/invoicing/void-requests/{id}/approval",
                "POST /api/v1/invoicing/void-requests/{id}/rejection",
                "GET /api/v1/invoicing/sequence-continuity", "GET /api/v1/invoicing/sequence-continuity/{id}",
                "GET /api/v1/collections/dunning-rules", "POST /api/v1/collections/dunning-rules",
                "GET /api/v1/collections/dunning-rules/{id}", "POST /api/v1/collections/dunning-rules/{id}/activation",
                "POST /api/v1/collections/dunning-rules/{id}/discard", "GET /api/v1/collections/dunning-simulation",
                "GET /health/live", "GET /health/ready"));
        assertThat(AdminProcessLauncher.routesOf(process)).containsExactlyInAnyOrderElementsOf(expected);

        assertProblem(get("/api/v1/auth/sessions"), 401, "authentication-required");
        assertProblem(get("/api/v1/anything"), 401, "authentication-required");
        assertProblem(send("POST", ROUTE, "Origin", AdminProcessLauncher.ALLOWED_ORIGIN), 401,
                "authentication-required");
    }

    @Test
    void anotherMethodOnTheRouteThatIsNotTheEndOfTheSessionIsForbiddenToAnAuthenticatedActor() {
        StaffAccountId ana = seedAccount(institution, ANA);
        UUID family = seedLiveFamily(institution, ana, false);
        String token = accessToken(ana, institution, family,
                Set.of(AuthenticationMethod.PASSWORD), now()).compact();

        // DELETE is no longer among them: it is the end of the current session, a public cookie route.
        for (String method : List.of("POST", "PUT", "PATCH")) {
            assertProblem(send(method, ROUTE, "Authorization", "Bearer " + token, "Origin",
                    AdminProcessLauncher.ALLOWED_ORIGIN), 403,
                    "forbidden");
        }
    }
}
