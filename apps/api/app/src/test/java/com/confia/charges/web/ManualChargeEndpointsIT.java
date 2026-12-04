package com.confia.charges.web;

import static com.confia.shared.web.harness.ProblemAssertions.assertProblem;
import static org.assertj.core.api.Assertions.assertThat;

import com.confia.bootstrap.AdminProcessLauncher;
import com.confia.charges.ChargesLedgerFixture;
import com.confia.identity.domain.StaffRole;
import com.confia.shared.security.AuthenticationMethod;
import com.confia.shared.security.SecurityContext;
import com.confia.shared.security.token.AccessTokenIssuer;
import com.confia.shared.security.token.CompactJws;
import com.confia.shared.security.token.SigningKey;
import com.confia.shared.security.token.SigningKeyRing;
import com.confia.shared.web.harness.HarnessProcess;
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
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;

/**
 * The routes of the manual charges on the real administrative process, started through the production launcher against a real
 * PostgreSQL with the least-privilege role of the application (docs/cortes/charges-manual-charges.md): the acceptance scenario of the
 * cut end to end (the request that moves no balance, the refusal of the requester, the approval by another administrator, the MANUAL
 * charge in the list and the statement, the ledger that balances, the audit trail with two actors, the void afterwards), the shape of
 * every answer, the validation, the roles without the permission and the isolation between institutions. Every token is made by the
 * production issuer; every amount, name and rate is fictional.
 */
class ManualChargeEndpointsIT extends ChargesLedgerFixture {

    private static final String RATE_LIMIT = "confia.web.rate-limit.";
    private static final String BASE = "/api/v1/charges/manual-charge-requests";
    private static final String WHY = "Reposicion de carne de estudiante";
    private static final String REJECTION = "No corresponde cobrar este carne";
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    private static KeyPair keys;
    private static CompactJws jws;
    private static ConfigurableApplicationContext process;
    private static int port;

    @BeforeAll
    static void startTheProcess() throws NoSuchAlgorithmException {
        keys = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        jws = new CompactJws(SigningKeyRing.of(SigningKey.signing(AdminProcessLauncher.signingKid(), keys.getPublic(),
                keys.getPrivate())));
        process = AdminProcessLauncher.launch(SharedPostgresContainer.jdbcUrl(), "confia_admin_app", TEST_PASSWORD,
                keys, Map.of(RATE_LIMIT + "admin-read.request-limit", "10000",
                        RATE_LIMIT + "admin-write.request-limit", "10000",
                        RATE_LIMIT + "admin-read-account.request-limit", "10000",
                        RATE_LIMIT + "admin-write-account.request-limit", "10000"));
        port = ((WebServerApplicationContext) process).getWebServer().getPort();
    }

    @AfterAll
    static void stopTheProcess() {
        process.close();
    }

    private record Member(UUID account, UUID institution, String token) {
    }

    private static String body(UUID student, UUID concept, String amount, String currency, String reason) {
        return "{\"studentId\":\"" + student + "\",\"paymentConceptId\":\"" + concept + "\",\"periodStart\":\"2027-02-01\","
                + "\"amount\":{\"amount\":\"" + amount + "\",\"currency\":\"" + currency + "\"},\"dueOn\":\"2027-02-15\","
                + "\"reason\":\"" + reason + "\"}";
    }

    private static String carne(Env env, UUID student) {
        return body(student, env.concept(), "500.00", "HNL", WHY);
    }

    private static String rejectBody(String reason) {
        return "{\"reason\":\"" + reason + "\"}";
    }

    // --- The acceptance scenario ---

    @Test
    void anAdministratorRequestsAManualChargeOfFiveHundredAndAnotherOneApprovesItEndToEnd() throws SQLException {
        Env env = seed(1);
        UUID student = env.students().get(0);
        Member requester = member(env.institution(), StaffRole.ADMINISTRATOR.code());
        Member approver = member(env.institution(), StaffRole.ADMINISTRATOR.code());

        HttpResponse<String> created = post(BASE, requester, carne(env, student), "request-1");

        assertThat(created.statusCode()).as(created.body()).isEqualTo(201);
        JsonNode pending = HarnessProcess.json(created);
        assertThat(pending.propertyNames()).containsExactly("id", "studentId", "studentCode", "paymentConceptId",
                "conceptCode", "conceptName", "conceptCategory", "periodLabel", "periodStart", "periodEnd", "dueOn", "base",
                "tax", "total", "taxRatePercent", "reason", "requestedBy", "requestedAt", "expiresAt", "status");
        assertThat(pending.get("status").asString()).isEqualTo("PENDING");
        assertThat(pending.get("base").get("amount").asString()).isEqualTo("500.00");
        assertThat(pending.get("base").get("currency").asString()).isEqualTo("HNL");
        assertThat(pending.get("tax").get("amount").asString()).isEqualTo("50.00");
        assertThat(pending.get("total").get("amount").asString()).isEqualTo("550.00");
        assertThat(pending.get("taxRatePercent").asString()).isEqualTo("10.0000");
        assertThat(pending.get("conceptCode").asString()).isEqualTo("COL");
        assertThat(pending.get("periodLabel").asString()).isEqualTo("2027-02");
        assertThat(pending.get("requestedBy").asString()).isEqualTo(requester.account().toString());
        assertThat(created.body()).as("the key never leaves the server").doesNotContain("request-1");
        String id = pending.get("id").asString();
        assertThat(balanceOf(env, student)).as("a pending request moves no balance").isEqualByComparingTo("0.00");
        assertThat(HarnessProcess.json(get("/api/v1/charges/students/" + student + "/charges", requester)).get("total")
                .asLong()).isZero();

        assertProblem(post(BASE + "/" + id + "/approve", requester, null, "approve-self"), 403, "self-approval-forbidden");
        assertProblem(post(BASE + "/" + id + "/reject", requester, rejectBody(REJECTION), "reject-self"), 403,
                "self-approval-forbidden");
        assertThat(balanceOf(env, student)).isEqualByComparingTo("0.00");

        HttpResponse<String> approved = post(BASE + "/" + id + "/approve", approver, null, "approve-1");

        assertThat(approved.statusCode()).as(approved.body()).isEqualTo(200);
        JsonNode decided = HarnessProcess.json(approved);
        assertThat(decided.get("status").asString()).isEqualTo("APPROVED");
        assertThat(decided.get("decision").get("kind").asString()).isEqualTo("APPROVED");
        assertThat(decided.get("decision").get("decidedBy").asString()).isEqualTo(approver.account().toString());
        String charge = decided.get("decision").get("chargeId").asString();
        JsonNode charges = HarnessProcess.json(get("/api/v1/charges/students/" + student + "/charges", approver));
        assertThat(charges.get("total").asLong()).isEqualTo(1);
        JsonNode item = charges.get("items").get(0);
        assertThat(item.get("id").asString()).isEqualTo(charge);
        assertThat(item.get("origin").asString()).isEqualTo("MANUAL");
        assertThat(item.get("base").get("amount").asString()).isEqualTo("500.00");
        assertThat(item.get("tax").get("amount").asString()).isEqualTo("50.00");
        assertThat(item.get("total").get("amount").asString()).isEqualTo("550.00");
        assertThat(item.get("status").asString()).isEqualTo("ACTIVE");
        JsonNode statement = HarnessProcess.json(get("/api/v1/charges/students/" + student
                + "/statement?from=2027-02-01&to=2027-02-28", approver));
        assertThat(statement.get("sections").get(0).get("closingBalance").get("amount").asString()).isEqualTo("550.00");
        assertThat(balanceOf(env, student)).isEqualByComparingTo("550.00");
        assertThat(decimal(env.institution(), "select coalesce(sum(case when side = 'DEBIT' then amount else -amount end), 0) "
                + "from ledger_entry where institution_id = ?", env.institution())).as("the ledger balances")
                .isEqualByComparingTo("0.00");
        assertThat(scalar(env.institution(), "select count(distinct actor_id) from shared_audit_log where institution_id = ? "
                + "and action in ('charges.manual_charge.requested', 'charges.manual_charge.approved')",
                env.institution())).as("the trail holds the request and the approval with different actors").isEqualTo(2);

        // The approval can be asked again with its key, and the approved request is read back with its decision.
        HttpResponse<String> replay = post(BASE + "/" + id + "/approve", approver, null, "approve-1");
        assertThat(replay.statusCode()).isEqualTo(200);
        assertThat(HarnessProcess.json(replay).get("decision").get("chargeId").asString()).isEqualTo(charge);
        JsonNode read = HarnessProcess.json(get(BASE + "/" + id, requester));
        assertThat(read.get("status").asString()).isEqualTo("APPROVED");
        assertThat(read.get("decision").get("chargeId").asString()).isEqualTo(charge);
        assertProblem(post(BASE + "/" + id + "/approve", approver, null, "approve-2"), 409, "manual-charge-already-decided");
        assertProblem(post(BASE + "/" + id + "/reject", approver, rejectBody(REJECTION), "reject-1"), 409,
                "manual-charge-already-decided");

        // And a manual charge is voided like any other.
        HttpResponse<String> voided = post("/api/v1/charges/" + charge + "/void", approver,
                "{\"reason\":\"" + REASON + "\"}", "void-1");
        assertThat(voided.statusCode()).as(voided.body()).isEqualTo(200);
        assertThat(balanceOf(env, student)).isEqualByComparingTo("0.00");
    }

    @Test
    void aRejectionLeavesTheBalanceAloneAndTheRequestShowsItsReason() throws SQLException {
        Env env = seed(1);
        UUID student = env.students().get(0);
        Member requester = member(env.institution(), StaffRole.ADMINISTRATOR.code());
        Member approver = member(env.institution(), StaffRole.SUPER_ADMIN.code());
        String id = HarnessProcess.json(post(BASE, requester, carne(env, student), "request-1")).get("id").asString();

        HttpResponse<String> rejected = post(BASE + "/" + id + "/reject", approver,
                rejectBody("El carne ya fue repuesto en secretaria"), "reject-1");

        assertThat(rejected.statusCode()).as(rejected.body()).isEqualTo(200);
        JsonNode json = HarnessProcess.json(rejected);
        assertThat(json.get("status").asString()).isEqualTo("REJECTED");
        assertThat(json.get("decision").get("kind").asString()).isEqualTo("REJECTED");
        assertThat(json.get("decision").get("reason").asString()).isEqualTo("El carne ya fue repuesto en secretaria");
        assertThat(json.get("decision").get("chargeId").isNull()).isTrue();
        assertThat(balanceOf(env, student)).isEqualByComparingTo("0.00");
        assertThat(scalar(env.institution(), "select count(*) from charges_charge where institution_id = ?",
                env.institution())).isZero();
        assertProblem(post(BASE + "/" + id + "/approve", approver, null, "approve-1"), 409, "manual-charge-already-decided");
    }

    // --- Validation ---

    @Test
    void theRequestNeedsItsKeyAndAValidBodyAndATargetOfTheInstitution() throws SQLException {
        Env env = seed(1);
        UUID student = env.students().get(0);
        Member admin = member(env.institution(), StaffRole.ADMINISTRATOR.code());

        assertProblem(post(BASE, admin, carne(env, student), null), 400, "idempotency-key-missing");
        assertProblem(post(BASE, admin, carne(env, student), "has space"), 400, "validation-failed");
        assertProblem(post(BASE, admin, body(student, env.concept(), "0.00", "HNL", WHY), "k1"), 400, "validation-failed");
        assertProblem(post(BASE, admin, body(student, env.concept(), "-5.00", "HNL", WHY), "k2"), 400, "validation-failed");
        assertProblem(post(BASE, admin, body(student, env.concept(), "10.005", "HNL", WHY), "k3"), 400, "validation-failed");
        assertProblem(post(BASE, admin, body(student, env.concept(), "10.00", "EUR", WHY), "k4"), 400, "validation-failed");
        assertProblem(post(BASE, admin, body(student, env.concept(), "10.00", "HNL", "corto"), "k5"), 400, "validation-failed");
        assertProblem(post(BASE, admin, body(student, env.concept(), "10.00", "HNL", "x".repeat(501)), "k6"), 400,
                "validation-failed");
        assertProblem(post(BASE, admin, "{\"studentId\":\"" + student + "\"}", "k7"), 400, "validation-failed");
        assertProblem(post(BASE, admin, carne(env, student).replace("2027-02-01", "2027-02-02"), "k8"), 400,
                "validation-failed");
        assertProblem(post(BASE, admin, carne(env, student).replace("2027-02-15", "2027-03-29"), "k9"), 400,
                "validation-failed");
        assertProblem(post(BASE, admin, carne(env, student).replace("2027-02-15", "2027-01-31"), "k10"), 400,
                "validation-failed");
        assertProblem(post(BASE, admin, carne(env, UUID.randomUUID()), "k11"), 404, "resource-not-found");
        assertProblem(post(BASE, admin, body(student, UUID.randomUUID(), "10.00", "HNL", WHY), "k12"), 404,
                "resource-not-found");
        assertThat(scalar(env.institution(), "select count(*) from charges_manual_charge_request where institution_id = ?",
                env.institution())).isZero();
        assertThat(post(BASE, admin, body(student, env.concept(), "0.01", "HNL", "x".repeat(20)), "k-ok").statusCode())
                .as("the smallest amount and exactly 20 characters are enough").isEqualTo(201);
    }

    @Test
    void theDecisionsNeedTheirKeyAndTheRejectionItsReasonAndAnUnknownRequestIsNotFound() throws SQLException {
        Env env = seed(1);
        Member requester = member(env.institution(), StaffRole.ADMINISTRATOR.code());
        Member approver = member(env.institution(), StaffRole.ADMINISTRATOR.code());
        String id = HarnessProcess.json(post(BASE, requester, carne(env, env.students().get(0)), "request-1")).get("id")
                .asString();

        assertProblem(post(BASE + "/" + id + "/approve", approver, null, null), 400, "idempotency-key-missing");
        assertProblem(post(BASE + "/" + id + "/reject", approver, rejectBody(REJECTION), null), 400,
                "idempotency-key-missing");
        assertProblem(post(BASE + "/" + id + "/reject", approver, rejectBody("corto"), "k1"), 400, "validation-failed");
        assertProblem(post(BASE + "/" + id + "/reject", approver, "{}", "k2"), 400, "validation-failed");
        assertProblem(post(BASE + "/" + UUID.randomUUID() + "/approve", approver, null, "k3"), 404, "resource-not-found");
        assertProblem(post(BASE + "/" + UUID.randomUUID() + "/reject", approver, rejectBody(REJECTION), "k4"), 404,
                "resource-not-found");
        assertProblem(get(BASE + "/" + UUID.randomUUID(), approver), 404, "resource-not-found");
        assertThat(scalar(env.institution(), "select count(*) from charges_manual_charge_decision where institution_id = ?",
                env.institution())).isZero();
    }

    @Test
    void theSameKeyWithAnotherBodyOrAnotherActorIsAMismatch() throws SQLException {
        Env env = seed(1);
        UUID student = env.students().get(0);
        Member admin = member(env.institution(), StaffRole.ADMINISTRATOR.code());
        Member other = member(env.institution(), StaffRole.ADMINISTRATOR.code());
        HttpResponse<String> first = post(BASE, admin, carne(env, student), "request-1");

        HttpResponse<String> replay = post(BASE, admin, carne(env, student), "request-1");

        assertThat(replay.statusCode()).isEqualTo(201);
        assertThat(HarnessProcess.json(replay).get("id").asString()).isEqualTo(HarnessProcess.json(first).get("id").asString());
        assertProblem(post(BASE, admin, body(student, env.concept(), "501.00", "HNL", WHY), "request-1"), 422,
                "idempotency-payload-mismatch");
        assertProblem(post(BASE, other, carne(env, student), "request-1"), 422, "idempotency-payload-mismatch");
        assertThat(scalar(env.institution(), "select count(*) from charges_manual_charge_request where institution_id = ?",
                env.institution())).isEqualTo(1);
    }

    // --- The inbox ---

    @Test
    void theInboxPagesFiltersAndShowsTheDerivedStatus() throws SQLException {
        Env env = seed(2);
        UUID first = env.students().get(0);
        UUID second = env.students().get(1);
        Member requester = member(env.institution(), StaffRole.ADMINISTRATOR.code());
        Member approver = member(env.institution(), StaffRole.ADMINISTRATOR.code());
        String toApprove = HarnessProcess.json(post(BASE, requester, carne(env, first), "request-1")).get("id").asString();
        String pending = HarnessProcess.json(post(BASE, requester, carne(env, second), "request-2")).get("id").asString();
        assertThat(post(BASE + "/" + toApprove + "/approve", approver, null, "approve-1").statusCode()).isEqualTo(200);

        JsonNode all = HarnessProcess.json(get(BASE, requester));
        assertThat(all.propertyNames()).containsExactly("items", "total", "page", "size");
        assertThat(all.get("total").asLong()).isEqualTo(2);
        assertThat(all.get("size").asInt()).isEqualTo(50);
        JsonNode approved = HarnessProcess.json(get(BASE + "?status=APPROVED", requester));
        assertThat(approved.get("total").asLong()).isEqualTo(1);
        assertThat(approved.get("items").get(0).get("id").asString()).isEqualTo(toApprove);
        JsonNode waiting = HarnessProcess.json(get(BASE + "?status=PENDING&studentId=" + second, requester));
        assertThat(waiting.get("items").get(0).get("id").asString()).isEqualTo(pending);
        assertThat(HarnessProcess.json(get(BASE + "?status=EXPIRED", requester)).get("total").asLong()).isZero();
        assertThat(HarnessProcess.json(get(BASE + "?status=REJECTED&studentId=" + first, requester)).get("total").asLong())
                .isZero();
        assertThat(HarnessProcess.json(get(BASE + "?size=1&page=1&sort=total,desc", requester)).get("items").size())
                .isEqualTo(1);
        assertProblem(get(BASE + "?status=PAID", requester), 400, "validation-failed");
        assertProblem(get(BASE + "?size=201", requester), 400, "validation-failed");
        assertProblem(get(BASE + "?size=0", requester), 400, "validation-failed");
        assertProblem(get(BASE + "?page=-1", requester), 400, "validation-failed");
        assertProblem(get(BASE + "?sort=reason", requester), 400, "validation-failed");
    }

    // --- Who can ---

    @Test
    void onlyAdministratorsRequestAndDecideAndEveryRoleThatReadsChargesReadsTheInbox() throws SQLException {
        Env env = seed(1);
        UUID student = env.students().get(0);
        Member admin = member(env.institution(), StaffRole.ADMINISTRATOR.code());
        String id = HarnessProcess.json(post(BASE, admin, carne(env, student), "request-1")).get("id").asString();

        for (StaffRole role : List.of(StaffRole.CASHIER, StaffRole.ACCOUNTING, StaffRole.AUDITOR)) {
            Member member = member(env.institution(), role.code());
            assertProblem(post(BASE, member, carne(env, student), "create-" + role.code()), 403, "forbidden");
            assertProblem(post(BASE + "/" + id + "/approve", member, null, "approve-" + role.code()), 403, "forbidden");
            assertProblem(post(BASE + "/" + id + "/reject", member, rejectBody(REJECTION), "reject-" + role.code()), 403,
                    "forbidden");
            assertThat(get(BASE, member).statusCode()).as(role.code()).isEqualTo(200);
            assertThat(get(BASE + "/" + id, member).statusCode()).as(role.code()).isEqualTo(200);
        }
        assertThat(scalar(env.institution(), "select count(*) from charges_manual_charge_decision where institution_id = ?",
                env.institution())).isZero();
        assertThat(send("POST", BASE, null, carne(env, student), "key-anonymous").statusCode()).isEqualTo(401);
        assertThat(send("POST", BASE + "/" + id + "/approve", null, null, "key-anonymous").statusCode()).isEqualTo(401);
        assertThat(send("GET", BASE, null, null).statusCode()).isEqualTo(401);
        assertThat(post(BASE + "/" + id + "/approve", member(env.institution(), StaffRole.SUPER_ADMIN.code()), null,
                "approve-super").statusCode()).isEqualTo(200);
    }

    @Test
    void aUserOfAnotherInstitutionCannotRequestForNorDecideNorReadThoseOfThisOne() throws SQLException {
        Env mine = seed(1);
        UUID student = mine.students().get(0);
        Member admin = member(mine.institution(), StaffRole.ADMINISTRATOR.code());
        String id = HarnessProcess.json(post(BASE, admin, carne(mine, student), "request-1")).get("id").asString();
        Env other = seed(1);
        Member theirs = member(other.institution(), StaffRole.ADMINISTRATOR.code());

        assertProblem(post(BASE, theirs, carne(mine, student), "key-1"), 404, "resource-not-found");
        assertProblem(post(BASE + "/" + id + "/approve", theirs, null, "key-2"), 404, "resource-not-found");
        assertProblem(post(BASE + "/" + id + "/reject", theirs, rejectBody(REJECTION), "key-3"), 404, "resource-not-found");
        assertProblem(get(BASE + "/" + id, theirs), 404, "resource-not-found");
        assertThat(HarnessProcess.json(get(BASE, theirs)).get("total").asLong()).isZero();
        assertThat(HarnessProcess.json(get(BASE + "?studentId=" + student, theirs)).get("total").asLong()).isZero();
        assertThat(balanceOf(mine, student)).isEqualByComparingTo("0.00");
        assertThat(scalar(mine.institution(), "select count(*) from charges_manual_charge_decision where institution_id = ?",
                mine.institution())).isZero();
    }

    // --- Sessions and HTTP ---

    private Member member(UUID institution, String roleCode) throws SQLException {
        UUID account = UUID.randomUUID();
        StaffRoleFixtures.committed(institution, account, roleCode);
        UUID family = UUID.randomUUID();
        Instant created = now().minus(Duration.ofMinutes(5));
        transactionRunner().execute(new SecurityContext("", "system", institution.toString(),
                UUID.randomUUID().toString()), () -> dsl.execute("""
                        insert into identity_refresh_token_family
                            (institution_id, id, account_id, second_factor_verified,
                             user_agent_fingerprint, created_at, last_used_at, absolute_expires_at)
                        values (?, ?, ?, true, ?, cast(? as timestamptz), cast(? as timestamptz),
                                cast(? as timestamptz))
                        """, institution, family, account,
                        com.confia.identity.domain.UserAgentFingerprint.of("agente-uno").value(), created.toString(),
                        created.toString(), created.plus(Duration.ofHours(12)).toString()));
        String token = new AccessTokenIssuer(jws, Clock.fixed(now(), ZoneOffset.UTC))
                .issueAccess(account, institution, family,
                        Set.of(AuthenticationMethod.PASSWORD, AuthenticationMethod.ONE_TIME_PASSWORD))
                .compact();
        return new Member(account, institution, token);
    }

    private static HttpResponse<String> get(String path, Member member) {
        return send("GET", path, member.token(), null);
    }

    private static HttpResponse<String> post(String path, Member member, String body, String idempotencyKey) {
        return send("POST", path, member.token(), body, idempotencyKey);
    }

    private static HttpResponse<String> send(String method, String path, String token, String body) {
        return send(method, path, token, body, null);
    }

    private static HttpResponse<String> send(String method, String path, String token, String body,
            String idempotencyKey) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(30)).method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        if (body != null) {
            request.header("Content-Type", "application/json");
        }
        if (idempotencyKey != null) {
            request.header("Idempotency-Key", idempotencyKey);
        }
        if (!method.equals("GET")) {
            request.header("Origin", AdminProcessLauncher.ALLOWED_ORIGIN);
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

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.SECONDS);
    }
}
