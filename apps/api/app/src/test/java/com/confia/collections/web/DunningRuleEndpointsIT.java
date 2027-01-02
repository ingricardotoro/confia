package com.confia.collections.web;

import static com.confia.shared.web.harness.ProblemAssertions.assertProblem;
import static org.assertj.core.api.Assertions.assertThat;

import com.confia.bootstrap.AdminProcessLauncher;
import com.confia.identity.domain.StaffRole;
import com.confia.shared.security.AuthenticationMethod;
import com.confia.shared.security.SecurityContext;
import com.confia.shared.security.token.AccessTokenIssuer;
import com.confia.shared.security.token.CompactJws;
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
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import tools.jackson.databind.JsonNode;

/**
 * The routes of the late-fee rules on the real administrative process, started through the production launcher against a real
 * PostgreSQL with the least-privilege role of the application (docs/cortes/collections-dunning-rules.md). Every token is made by the
 * production issuer; the accounts, the roles and the institution are seeded as the owner of the schema; every test has an institution
 * of its own.
 *
 * <p>The Administrator registers and the Super Administrator activates (both hold {@code collections:approve}, only they hold {@code
 * collections:configure}); a person who registered is the one the dual control must stop; the cashier and the auditor only read;
 * accounting reads but neither configures nor approves. Every case asserts the status, the problem code, the row and the audit entries.
 */
class DunningRuleEndpointsIT extends CommittingPostgresIntegrationTest {

    private static final String RULES = "/api/v1/collections/dunning-rules";
    private static final String SIMULATION = "/api/v1/collections/dunning-simulation";
    private static final String RATE_LIMIT = "confia.web.rate-limit.";
    private static final ZoneId HONDURAS = ZoneId.of("America/Tegucigalpa");
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    private static KeyPair keys;
    private static CompactJws jws;
    private static ConfigurableApplicationContext process;
    private static int port;

    @BeforeAll
    static void startTheProcess() throws NoSuchAlgorithmException {
        keys = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        jws = new CompactJws(SigningKeyRing.of(SigningKey.signing(
                AdminProcessLauncher.signingKid(), keys.getPublic(), keys.getPrivate())));
        process = AdminProcessLauncher.launch(SharedPostgresContainer.jdbcUrl(),
                "confia_admin_app", TEST_PASSWORD, keys, Map.of(
                        RATE_LIMIT + "admin-read.request-limit", "10000",
                        RATE_LIMIT + "admin-write.request-limit", "10000",
                        RATE_LIMIT + "admin-read-account.request-limit", "10000",
                        RATE_LIMIT + "admin-write-account.request-limit", "10000"));
        port = ((WebServerApplicationContext) process).getWebServer().getPort();
    }

    @AfterAll
    static void stopTheProcess() {
        process.close();
    }

    /** One seeded staff member of one institution, with its live session and its token. */
    private record Member(UUID account, UUID institution, UUID family, String token) {
    }

    private static LocalDate today() {
        return LocalDate.now(HONDURAS);
    }

    // --- The acceptance criterion ---

    @Test
    void anAdministratorRegistersTheSuperAdministratorActivatesAndTheListAndTheAuditShowIt() throws SQLException {
        Member administrator = member(StaffRole.ADMINISTRATOR.code());
        Member superAdmin = sameInstitution(administrator.institution(), StaffRole.SUPER_ADMIN.code());

        HttpResponse<String> registered = post(RULES, administrator, fixedBody(5, "50.00", "200.00", today().plusDays(1)));
        JsonNode rule = created(registered);
        String id = rule.get("id").asString();
        assertThat(registered.headers().allValues("Cache-Control")).containsExactly("no-store");
        assertThat(rule.propertyNames()).containsExactly("id", "graceDays", "feeType", "fixedFee", "percentage", "cap", "currency",
                "exemptScholarships", "validFrom", "validTo", "status", "registeredBy", "activatedBy", "activatedAt", "closedAt",
                "discardedBy", "discardedAt", "version", "createdAt", "updatedAt");
        assertThat(rule.get("status").asString()).isEqualTo("pending");
        assertThat(rule.get("graceDays").asInt()).isEqualTo(5);
        assertThat(rule.get("feeType").asString()).isEqualTo("fixed");
        assertThat(rule.get("fixedFee").propertyNames()).containsExactly("amount", "currency");
        assertThat(rule.get("fixedFee").get("amount").isString()).isTrue();
        assertThat(rule.get("fixedFee").get("amount").asString()).isEqualTo("50.00");
        assertThat(rule.get("cap").get("amount").asString()).isEqualTo("200.00");
        assertThat(rule.get("cap").get("currency").asString()).isEqualTo("HNL");
        assertThat(rule.get("percentage").isNull()).isTrue();
        assertThat(rule.get("registeredBy").asString()).isEqualTo(administrator.account().toString());
        assertThat(rule.get("activatedBy").isNull()).isTrue();
        assertThat(rule.get("validTo").isNull()).isTrue();
        assertThat(rule.get("version").asLong()).isZero();
        assertThat(rowOf(id)).containsEntry("status", "pending").containsEntry("registered_by", administrator.account().toString())
                .containsEntry("activated_by", null).containsEntry("fixed_fee_amount", "50.0000");

        HttpResponse<String> activated = post(RULES + "/" + id + "/activation", superAdmin, null);
        JsonNode active = HarnessProcess.json(activated);
        assertThat(activated.statusCode()).as(activated.body()).isEqualTo(200);
        assertThat(active.get("status").asString()).isEqualTo("active");
        assertThat(active.get("activatedBy").asString()).isEqualTo(superAdmin.account().toString());
        assertThat(active.get("registeredBy").asString()).isEqualTo(administrator.account().toString());
        assertThat(active.get("version").asLong()).isEqualTo(1);
        assertThat(rowOf(id)).containsEntry("status", "active").containsEntry("activated_by", superAdmin.account().toString());

        JsonNode page = HarnessProcess.json(get(RULES, superAdmin));
        assertThat(page.propertyNames()).containsExactly("items", "total", "page", "size");
        assertThat(page.get("total").asLong()).isEqualTo(1);
        assertThat(page.get("items").get(0).get("status").asString()).isEqualTo("active");
        assertThat(HarnessProcess.json(get(RULES + "/" + id, administrator)).get("id").asString()).isEqualTo(id);

        List<String[]> entries = entriesOf(administrator.institution());
        assertThat(entries).extracting(entry -> entry[0]).containsExactly("collections.dunning-rule.registered",
                "collections.dunning-rule.activated");
        assertThat(entries.get(0)[1]).isEqualTo("collections.dunning_rule");
        assertThat(entries.get(0)[2]).isEqualTo(id);
        assertThat(entries.get(0)[3]).isNull();
        assertThat(entries.get(0)[4]).contains("\"status\": \"pending\"").contains("\"feeType\": \"fixed\"")
                .contains("\"fixedFee\": \"50.0000\"").contains("\"cap\": \"200.0000\"").contains("\"graceDays\": 5");
        assertThat(entries.get(0)[6]).isEqualTo(administrator.account().toString());
        assertThat(entries.get(1)[3]).contains("\"status\": \"pending\"");
        assertThat(entries.get(1)[4]).contains("\"status\": \"active\"")
                .contains("\"activatedBy\": \"" + superAdmin.account() + "\"")
                .contains("\"registeredBy\": \"" + administrator.account() + "\"");
        assertThat(entries.get(1)[6]).isEqualTo(superAdmin.account().toString());
        assertThat(entries.get(1)[7]).isEqualTo(superAdmin.account().toString());
    }

    @Test
    void aPercentageRuleIsRegisteredWithFourDecimalsAndTheEdgeNeedsNoIdempotencyKey() throws SQLException {
        Member administrator = member(StaffRole.ADMINISTRATOR.code());

        JsonNode rule = created(post(RULES, administrator, percentageBody(0, "2.5", "300.00", today())));

        assertThat(rule.get("feeType").asString()).isEqualTo("percentage");
        assertThat(rule.get("percentage").asString()).isEqualTo("2.5000");
        assertThat(rule.get("fixedFee").isNull()).isTrue();
        assertThat(rowOf(rule.get("id").asString())).containsEntry("percentage", "2.5000").containsEntry("fixed_fee_amount", null);
    }

    // --- Permissions and dual control ---

    @Test
    void theCashierAndTheAuditorReadButNeitherConfiguresNorApprovesAndAccountingDoesNotConfigure() throws SQLException {
        Member administrator = member(StaffRole.ADMINISTRATOR.code());
        Member cashier = sameInstitution(administrator.institution(), StaffRole.CASHIER.code());
        Member auditor = sameInstitution(administrator.institution(), StaffRole.AUDITOR.code());
        Member accounting = sameInstitution(administrator.institution(), StaffRole.ACCOUNTING.code());
        String id = created(post(RULES, administrator, fixedBody(5, "50.00", "200.00", today()))).get("id").asString();
        int entries = entriesOf(administrator.institution()).size();

        for (Member reader : List.of(cashier, auditor, accounting)) {
            assertThat(get(RULES, reader).statusCode()).isEqualTo(200);
            assertThat(get(RULES + "/" + id, reader).statusCode()).isEqualTo(200);
        }
        for (Member denied : List.of(cashier, auditor, accounting)) {
            assertProblem(post(RULES, denied, fixedBody(5, "50.00", "200.00", today())), 403, "forbidden");
            assertProblem(post(RULES + "/" + id + "/discard", denied, null), 403, "forbidden");
        }
        for (Member denied : List.of(cashier, auditor, accounting)) {
            assertProblem(post(RULES + "/" + id + "/activation", denied, null), 403, "forbidden");
        }

        assertThat(rowOf(id)).containsEntry("status", "pending").containsEntry("version", "0");
        assertThat(rowCountOf(administrator.institution())).isEqualTo(1);
        assertThat(entriesOf(administrator.institution())).hasSize(entries);
    }

    @Test
    void theRegistrantCannotActivateTheirOwnRuleWhoeverTheyAreButAnotherPersonWithTheSameRoleCan() throws SQLException {
        Member first = member(StaffRole.SUPER_ADMIN.code());
        Member second = sameInstitution(first.institution(), StaffRole.SUPER_ADMIN.code());
        String id = created(post(RULES, first, fixedBody(5, "50.00", "200.00", today()))).get("id").asString();

        assertProblem(post(RULES + "/" + id + "/activation", first, null), 403, "self-approval-forbidden");
        assertThat(rowOf(id)).containsEntry("status", "pending").containsEntry("activated_by", null).containsEntry("version", "0");

        HttpResponse<String> activated = post(RULES + "/" + id + "/activation", second, null);
        assertThat(activated.statusCode()).as(activated.body()).isEqualTo(200);
        assertThat(entriesOf(first.institution())).extracting(entry -> entry[0])
                .containsExactly("collections.dunning-rule.registered", "collections.dunning-rule.activated");
    }

    @Test
    void theDatabaseRefusesAnActivationByTheRegistrantWhateverTheApplicationDoes() throws SQLException {
        Member administrator = member(StaffRole.ADMINISTRATOR.code());
        String id = created(post(RULES, administrator, fixedBody(5, "50.00", "200.00", today()))).get("id").asString();

        try (Connection connection = StaffRoleFixtures.ownerTransaction(administrator.institution());
                PreparedStatement statement = connection.prepareStatement("""
                        update collections_dunning_rule set status = 'active', activated_by = registered_by,
                            activated_at = clock_timestamp(), version = 1 where id = ?
                        """)) {
            statement.setObject(1, UUID.fromString(id));
            org.assertj.core.api.Assertions.assertThatThrownBy(statement::executeUpdate).isInstanceOf(SQLException.class)
                    .hasMessageContaining("collections_dunning_rule_dual_control_chk");
        }
        assertThat(rowOf(id)).containsEntry("status", "pending");
    }

    // --- The life cycle ---

    @Test
    void activatingANewRuleClosesTheOneInForceTheDayBeforeItStartsAndAuditsBoth() throws SQLException {
        Member administrator = member(StaffRole.ADMINISTRATOR.code());
        Member superAdmin = sameInstitution(administrator.institution(), StaffRole.SUPER_ADMIN.code());
        String first = created(post(RULES, administrator, fixedBody(5, "50.00", "200.00", today()))).get("id").asString();
        String second = created(post(RULES, administrator, fixedBody(2, "80.00", "300.00", today().plusDays(10)))).get("id").asString();
        assertThat(post(RULES + "/" + first + "/activation", superAdmin, null).statusCode()).isEqualTo(200);

        HttpResponse<String> activated = post(RULES + "/" + second + "/activation", superAdmin, null);

        assertThat(activated.statusCode()).as(activated.body()).isEqualTo(200);
        JsonNode closed = HarnessProcess.json(get(RULES + "/" + first, administrator));
        assertThat(closed.get("status").asString()).isEqualTo("closed");
        assertThat(closed.get("validTo").asString()).isEqualTo(today().plusDays(9).toString());
        assertThat(closed.get("closedAt").isNull()).isFalse();
        assertThat(rowOf(second)).containsEntry("status", "active");
        assertThat(rowOf(first)).containsEntry("status", "closed").containsEntry("valid_to", today().plusDays(9).toString());
        assertThat(activeCountOf(administrator.institution())).isEqualTo(1);
        assertThat(entriesOf(administrator.institution())).extracting(entry -> entry[0]).containsExactly(
                "collections.dunning-rule.registered", "collections.dunning-rule.registered",
                "collections.dunning-rule.activated", "collections.dunning-rule.closed", "collections.dunning-rule.activated");
        assertThat(HarnessProcess.json(get(RULES + "?status=closed", administrator)).get("total").asLong()).isEqualTo(1);
        assertThat(HarnessProcess.json(get(RULES + "?status=active", administrator)).get("total").asLong()).isEqualTo(1);
    }

    @Test
    void aRuleThatDoesNotStartAfterTheOneInForceIsRefusedAndTheOneInForceStays() throws SQLException {
        Member administrator = member(StaffRole.ADMINISTRATOR.code());
        Member superAdmin = sameInstitution(administrator.institution(), StaffRole.SUPER_ADMIN.code());
        String first = created(post(RULES, administrator, fixedBody(5, "50.00", "200.00", today()))).get("id").asString();
        String same = created(post(RULES, administrator, fixedBody(1, "10.00", "20.00", today()))).get("id").asString();
        assertThat(post(RULES + "/" + first + "/activation", superAdmin, null).statusCode()).isEqualTo(200);
        int entries = entriesOf(administrator.institution()).size();

        assertProblem(post(RULES + "/" + same + "/activation", superAdmin, null), 409, "dunning-rule-start-not-after-active");

        assertThat(rowOf(first)).containsEntry("status", "active");
        assertThat(rowOf(same)).containsEntry("status", "pending");
        assertThat(entriesOf(administrator.institution())).hasSize(entries);
    }

    @Test
    void aRuleThatIsNotPendingCannotBeActivatedOrDiscardedAgainAndAPendingOneIsDiscarded() throws SQLException {
        Member administrator = member(StaffRole.ADMINISTRATOR.code());
        Member superAdmin = sameInstitution(administrator.institution(), StaffRole.SUPER_ADMIN.code());
        String id = created(post(RULES, administrator, fixedBody(5, "50.00", "200.00", today()))).get("id").asString();

        HttpResponse<String> discarded = post(RULES + "/" + id + "/discard", administrator, null);

        assertThat(discarded.statusCode()).as(discarded.body()).isEqualTo(200);
        JsonNode body = HarnessProcess.json(discarded);
        assertThat(body.get("status").asString()).isEqualTo("discarded");
        assertThat(body.get("discardedBy").asString()).isEqualTo(administrator.account().toString());
        assertProblem(post(RULES + "/" + id + "/discard", administrator, null), 409, "invalid-dunning-rule-state");
        assertProblem(post(RULES + "/" + id + "/activation", superAdmin, null), 409, "invalid-dunning-rule-state");
        assertThat(rowOf(id)).containsEntry("status", "discarded");
        assertThat(entriesOf(administrator.institution())).extracting(entry -> entry[0])
                .containsExactly("collections.dunning-rule.registered", "collections.dunning-rule.discarded");
    }

    @Test
    void twoActivationsAtTheSameTimeLeaveOneActiveRuleAndTheLoserAnswers409() throws Exception {
        Member administrator = member(StaffRole.ADMINISTRATOR.code());
        Member firstApprover = sameInstitution(administrator.institution(), StaffRole.SUPER_ADMIN.code());
        Member secondApprover = sameInstitution(administrator.institution(), StaffRole.SUPER_ADMIN.code());
        String one = created(post(RULES, administrator, fixedBody(5, "50.00", "200.00", today()))).get("id").asString();
        String two = created(post(RULES, administrator, fixedBody(3, "60.00", "300.00", today()))).get("id").asString();

        List<Integer> statuses = concurrently(
                () -> post(RULES + "/" + one + "/activation", firstApprover, null).statusCode(),
                () -> post(RULES + "/" + two + "/activation", secondApprover, null).statusCode());

        assertThat(statuses).as("one wins and the other is refused").containsExactlyInAnyOrder(200, 409);
        assertThat(activeCountOf(administrator.institution())).isEqualTo(1);
        assertThat(entriesOf(administrator.institution()).stream().filter(entry -> entry[0].endsWith(".activated")).count())
                .isEqualTo(1);
    }

    @Test
    void twoActivationsOfTheSameRuleAtTheSameTimeActivateItOnce() throws Exception {
        Member administrator = member(StaffRole.ADMINISTRATOR.code());
        Member firstApprover = sameInstitution(administrator.institution(), StaffRole.SUPER_ADMIN.code());
        Member secondApprover = sameInstitution(administrator.institution(), StaffRole.SUPER_ADMIN.code());
        String id = created(post(RULES, administrator, fixedBody(5, "50.00", "200.00", today()))).get("id").asString();

        List<Integer> statuses = concurrently(() -> post(RULES + "/" + id + "/activation", firstApprover, null).statusCode(),
                () -> post(RULES + "/" + id + "/activation", secondApprover, null).statusCode());

        assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        assertThat(rowOf(id)).containsEntry("version", "1");
    }

    // --- A revoked session ---

    @Test
    void aRevokedSessionIsRefusedOnTheWritesAndOnTheReadsOfTheRules() throws SQLException {
        Member administrator = member(StaffRole.SUPER_ADMIN.code());
        String id = created(post(RULES, administrator, fixedBody(5, "50.00", "200.00", today()))).get("id").asString();
        assertThat(get(RULES, administrator).statusCode()).isEqualTo(200);

        try (Connection connection = StaffRoleFixtures.ownerTransaction(administrator.institution());
                PreparedStatement statement = connection.prepareStatement("""
                        update identity_refresh_token_family
                           set revoked_at = now(), revoked_reason = 'password_change'
                         where institution_id = ? and id = ?
                        """)) {
            statement.setObject(1, administrator.institution());
            statement.setObject(2, administrator.family());
            assertThat(statement.executeUpdate()).isEqualTo(1);
            connection.commit();
        }

        assertProblem(get(RULES, administrator), 401, "token-invalid");
        assertProblem(get(RULES + "/" + id, administrator), 401, "token-invalid");
        assertProblem(get(SIMULATION + "?studentId=" + UUID.randomUUID(), administrator), 401, "token-invalid");
        assertProblem(post(RULES, administrator, fixedBody(5, "50.00", "200.00", today())), 401, "token-invalid");
        assertProblem(post(RULES + "/" + id + "/discard", administrator, null), 401, "token-invalid");
        assertProblem(post(RULES + "/" + id + "/activation", administrator, null), 401, "token-invalid");
        assertThat(rowOf(id)).containsEntry("status", "pending");
        assertThat(rowCountOf(administrator.institution())).isEqualTo(1);
    }

    // --- Validation at the edge ---

    @Test
    void aBodyThatBreaksARuleIsRefusedWith400AndNothingIsWrittenNorAudited() throws SQLException {
        Member administrator = member(StaffRole.ADMINISTRATOR.code());
        String start = "\"validFrom\":\"" + today() + "\"";
        String cap = "\"cap\":{\"amount\":\"200.00\",\"currency\":\"HNL\"}";
        String fixedFee = "\"fixedFee\":{\"amount\":\"50.00\",\"currency\":\"HNL\"}";
        List<String> bodies = List.of(
                "{\"graceDays\":5,\"feeType\":\"fixed\"," + cap + "," + start + "}",
                "{\"graceDays\":5,\"feeType\":\"percentage\"," + fixedFee + "," + cap + "," + start + "}",
                "{\"graceDays\":5,\"feeType\":\"fixed\"," + fixedFee + ",\"percentage\":\"5\"," + cap + "," + start + "}",
                "{\"graceDays\":-1,\"feeType\":\"fixed\"," + fixedFee + "," + cap + "," + start + "}",
                "{\"graceDays\":366,\"feeType\":\"fixed\"," + fixedFee + "," + cap + "," + start + "}",
                "{\"graceDays\":1.5,\"feeType\":\"fixed\"," + fixedFee + "," + cap + "," + start + "}",
                "{\"graceDays\":\"5\",\"feeType\":\"fixed\"," + fixedFee + "," + cap + "," + start + "}",
                "{\"graceDays\":5,\"feeType\":\"weekly\"," + fixedFee + "," + cap + "," + start + "}",
                "{\"graceDays\":5,\"feeType\":\"percentage\",\"percentage\":\"0\"," + cap + "," + start + "}",
                "{\"graceDays\":5,\"feeType\":\"percentage\",\"percentage\":\"100.0001\"," + cap + "," + start + "}",
                "{\"graceDays\":5,\"feeType\":\"percentage\",\"percentage\":\"1.00001\"," + cap + "," + start + "}",
                "{\"graceDays\":5,\"feeType\":\"percentage\",\"percentage\":5," + cap + "," + start + "}",
                "{\"graceDays\":5,\"feeType\":\"fixed\",\"fixedFee\":{\"amount\":50.00,\"currency\":\"HNL\"}," + cap + "," + start + "}",
                "{\"graceDays\":5,\"feeType\":\"fixed\",\"fixedFee\":{\"amount\":\"50.005\",\"currency\":\"HNL\"}," + cap + "," + start + "}",
                "{\"graceDays\":5,\"feeType\":\"fixed\",\"fixedFee\":{\"amount\":\"0\",\"currency\":\"HNL\"}," + cap + "," + start + "}",
                "{\"graceDays\":5,\"feeType\":\"fixed\"," + fixedFee + ",\"cap\":{\"amount\":\"0\",\"currency\":\"HNL\"}," + start + "}",
                "{\"graceDays\":5,\"feeType\":\"fixed\"," + fixedFee + ",\"cap\":{\"amount\":\"-5\",\"currency\":\"HNL\"}," + start + "}",
                "{\"graceDays\":5,\"feeType\":\"fixed\"," + fixedFee + ",\"cap\":{\"amount\":\"200.00\",\"currency\":\"EUR\"}," + start + "}",
                "{\"graceDays\":5,\"feeType\":\"fixed\",\"fixedFee\":{\"amount\":\"50.00\",\"currency\":\"USD\"}," + cap + "," + start + "}",
                "{\"graceDays\":5,\"feeType\":\"fixed\"," + fixedFee + "," + cap + ",\"validFrom\":\"" + today().minusDays(1) + "\"}",
                "{\"graceDays\":5,\"feeType\":\"fixed\"," + fixedFee + "," + cap + ",\"validFrom\":\"2101-01-01\"}",
                "{\"graceDays\":5,\"feeType\":\"fixed\"," + fixedFee + "," + cap + "}",
                "{\"graceDays\":5,\"feeType\":\"fixed\"," + fixedFee + "," + cap + "," + start + ",\"status\":\"active\"}",
                "{\"graceDays\":5,\"feeType\":\"fixed\"," + fixedFee + "," + cap + "," + start
                        + ",\"exemptScholarshipIds\":[\"" + UUID.randomUUID() + "\"]}",
                "{\"graceDays\":5,\"feeType\":\"fixed\"," + fixedFee + "," + cap + "," + start + ",\"exemptScholarshipIds\":[null]}",
                "not json");

        for (String body : bodies) {
            HttpResponse<String> response = post(RULES, administrator, body);
            assertProblem(response, 400, "validation-failed");
        }

        assertThat(rowCountOf(administrator.institution())).isZero();
        assertThat(entriesOf(administrator.institution())).isEmpty();
    }

    @Test
    void theListRefusesAnUnknownStatusASortOutsideTheListAndAPageOutOfRange() throws SQLException {
        Member administrator = member(StaffRole.ADMINISTRATOR.code());

        assertProblem(get(RULES + "?status=deleted", administrator), 400, "validation-failed");
        assertProblem(get(RULES + "?sort=registeredBy", administrator), 400, "validation-failed");
        assertProblem(get(RULES + "?page=-1", administrator), 400, "validation-failed");
        assertProblem(get(RULES + "?size=0", administrator), 400, "validation-failed");
        assertProblem(get(RULES + "/not-a-uuid", administrator), 400, "validation-failed");
        assertProblem(get(RULES + "?size=500", administrator), 400, "validation-failed");
        assertThat(HarnessProcess.json(get(RULES + "?size=200", administrator)).get("size").asInt())
                .as("the limit of the server is 200 rows").isEqualTo(200);
    }

    // --- Isolation between institutions ---

    @Test
    void anInstitutionNeverReadsActivatesDiscardsNorSimulatesWhatAnotherOwns() throws SQLException {
        Member mine = member(StaffRole.SUPER_ADMIN.code());
        Member theirs = member(StaffRole.SUPER_ADMIN.code());
        String id = created(post(RULES, mine, fixedBody(5, "50.00", "200.00", today()))).get("id").asString();

        assertThat(HarnessProcess.json(get(RULES, theirs)).get("total").asLong()).isZero();
        assertProblem(get(RULES + "/" + id, theirs), 404, "resource-not-found");
        assertProblem(post(RULES + "/" + id + "/activation", theirs, null), 404, "resource-not-found");
        assertProblem(post(RULES + "/" + id + "/discard", theirs, null), 404, "resource-not-found");
        assertProblem(get(SIMULATION + "?studentId=" + UUID.randomUUID() + "&ruleId=" + id, theirs), 404, "resource-not-found");

        assertThat(rowOf(id)).containsEntry("status", "pending").containsEntry("version", "0");
        assertThat(entriesOf(theirs.institution())).isEmpty();
        created(post(RULES, theirs, fixedBody(1, "10.00", "20.00", today())));
        assertThat(rowCountOf(mine.institution())).isEqualTo(1);
        assertThat(rowCountOf(theirs.institution())).isEqualTo(1);
    }

    // --- The simulation ---

    @Test
    void theSimulationNeedsAKnownStudentAndATodayOrLaterCutoffAndTheCashierMayAskForIt() throws SQLException {
        Member administrator = member(StaffRole.ADMINISTRATOR.code());
        Member superAdmin = sameInstitution(administrator.institution(), StaffRole.SUPER_ADMIN.code());
        Member cashier = sameInstitution(administrator.institution(), StaffRole.CASHIER.code());
        UUID student = UUID.randomUUID();

        assertProblem(get(SIMULATION + "?studentId=" + student, cashier), 404, "resource-not-found");
        assertProblem(get(SIMULATION, cashier), 400, "validation-failed");
        assertProblem(get(SIMULATION + "?studentId=abc", cashier), 400, "validation-failed");
        assertProblem(get(SIMULATION + "?studentId=" + student + "&cutoffDate=2027-13-40", cashier), 400, "validation-failed");
        assertProblem(get(SIMULATION + "?studentId=" + student + "&cutoffDate=" + today().minusDays(1), cashier), 400,
                "validation-failed");

        String id = created(post(RULES, administrator, fixedBody(5, "50.00", "200.00", today()))).get("id").asString();
        assertThat(post(RULES + "/" + id + "/activation", superAdmin, null).statusCode()).isEqualTo(200);
        assertProblem(get(SIMULATION + "?studentId=" + student, cashier), 404, "resource-not-found");
        assertProblem(get(SIMULATION + "?studentId=" + student + "&ruleId=" + UUID.randomUUID(), cashier), 404,
                "resource-not-found");

        assertThat(entriesOf(administrator.institution())).extracting(entry -> entry[0])
                .as("a refused simulation leaves no trace of a run").doesNotContain("collections.dunning-simulation.run");
    }

    // --- Seeding ---

    /** A fresh account in a fresh institution (with its row) with the role, a live session and its token. */
    private Member member(String roleCode) throws SQLException {
        UUID institution = UUID.randomUUID();
        seedInstitution(institution);
        return sameInstitution(institution, roleCode);
    }

    private Member sameInstitution(UUID institution, String roleCode) throws SQLException {
        UUID account = UUID.randomUUID();
        StaffRoleFixtures.committed(institution, account, roleCode);
        UUID family = seedLiveFamily(institution, account);
        String token = new AccessTokenIssuer(jws, Clock.fixed(now(), ZoneOffset.UTC))
                .issueAccess(account, institution, family,
                        Set.of(AuthenticationMethod.PASSWORD, AuthenticationMethod.ONE_TIME_PASSWORD))
                .compact();
        return new Member(account, institution, family, token);
    }

    private static void seedInstitution(UUID institution) throws SQLException {
        try (Connection connection = StaffRoleFixtures.ownerTransaction(institution);
                PreparedStatement statement = connection.prepareStatement("""
                        insert into organization_institution
                            (id, legal_name, rtn, address, default_currency, locale, timezone)
                        values (?, 'Colegio de prueba', '08011999123456', 'Tegucigalpa', 'HNL', 'es-HN',
                                'America/Tegucigalpa')
                        """)) {
            statement.setObject(1, institution);
            statement.executeUpdate();
            connection.commit();
        }
    }

    private UUID seedLiveFamily(UUID tenant, UUID account) {
        UUID family = UUID.randomUUID();
        Instant created = now().minus(Duration.ofMinutes(5));
        transactionRunner().execute(
                new SecurityContext("", "system", tenant.toString(), UUID.randomUUID().toString()),
                () -> dsl.execute("""
                        insert into identity_refresh_token_family
                            (institution_id, id, account_id, second_factor_verified,
                             user_agent_fingerprint, created_at, last_used_at, absolute_expires_at)
                        values (?, ?, ?, true, ?, cast(? as timestamptz), cast(? as timestamptz),
                                cast(? as timestamptz))
                        """, tenant, family, account,
                        com.confia.identity.domain.UserAgentFingerprint.of("agente-uno").value(),
                        created.toString(), created.toString(),
                        created.plus(Duration.ofHours(12)).toString()));
        return family;
    }

    private static Instant now() {
        return Instant.now().truncatedTo(ChronoUnit.SECONDS);
    }

    // --- Bodies and reading responses ---

    private static String fixedBody(int grace, String fee, String cap, LocalDate from) {
        return "{\"graceDays\":" + grace + ",\"feeType\":\"fixed\",\"fixedFee\":{\"amount\":\"" + fee
                + "\",\"currency\":\"HNL\"},\"cap\":{\"amount\":\"" + cap + "\",\"currency\":\"HNL\"},\"validFrom\":\"" + from + "\"}";
    }

    private static String percentageBody(int grace, String percentage, String cap, LocalDate from) {
        return "{\"graceDays\":" + grace + ",\"feeType\":\"percentage\",\"percentage\":\"" + percentage
                + "\",\"cap\":{\"amount\":\"" + cap + "\",\"currency\":\"HNL\"},\"validFrom\":\"" + from + "\"}";
    }

    private static JsonNode created(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return HarnessProcess.json(response);
    }

    /** Runs the calls at the same instant on their own threads; their results in the order given. */
    @SafeVarargs
    private static List<Integer> concurrently(Callable<Integer>... calls) throws Exception {
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(calls.length);
        try {
            List<Future<Integer>> answers = new ArrayList<>();
            for (Callable<Integer> call : calls) {
                answers.add(pool.submit(() -> {
                    start.await();
                    return call.call();
                }));
            }
            start.countDown();
            List<Integer> statuses = new ArrayList<>();
            for (Future<Integer> answer : answers) {
                statuses.add(answer.get());
            }
            return statuses;
        } finally {
            pool.shutdownNow();
        }
    }

    // --- Reading the database as the superuser of the container ---

    private static long countOf(String sql, UUID institution) throws SQLException {
        try (Connection connection = SharedPostgresContainer.connectionAs("postgres");
                PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setObject(1, institution);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                return result.getLong(1);
            }
        }
    }

    private static long rowCountOf(UUID institution) throws SQLException {
        return countOf("select count(*) from collections_dunning_rule where institution_id = ?", institution);
    }

    private static long activeCountOf(UUID institution) throws SQLException {
        return countOf("select count(*) from collections_dunning_rule where institution_id = ? and status = 'active'", institution);
    }

    /** The columns of a row that a case asserts, as text; a null column is a null. */
    private static Map<String, String> rowOf(String id) throws SQLException {
        try (Connection connection = SharedPostgresContainer.connectionAs("postgres");
                PreparedStatement statement = connection.prepareStatement("""
                        select status, version::text, registered_by::text, activated_by::text, fixed_fee_amount::text,
                               percentage::text, valid_to::text
                          from collections_dunning_rule where id = ?
                        """)) {
            statement.setObject(1, UUID.fromString(id));
            try (ResultSet result = statement.executeQuery()) {
                assertThat(result.next()).as("the row exists").isTrue();
                Map<String, String> row = new java.util.HashMap<>();
                row.put("status", result.getString(1));
                row.put("version", result.getString(2));
                row.put("registered_by", result.getString(3));
                row.put("activated_by", result.getString(4));
                row.put("fixed_fee_amount", result.getString(5));
                row.put("percentage", result.getString(6));
                row.put("valid_to", result.getString(7));
                return row;
            }
        }
    }

    /** action, entity type, entity id, before, after, reason, actor, approver of every entry of collections, oldest first. */
    private static List<String[]> entriesOf(UUID institution) throws SQLException {
        List<String[]> rows = new ArrayList<>();
        try (Connection connection = SharedPostgresContainer.connectionAs("postgres");
                PreparedStatement statement = connection.prepareStatement("""
                        select action, entity_type, entity_id, before_value::text, after_value::text, reason,
                               actor_id::text, approver_id::text
                          from shared_audit_log
                         where institution_id = ? and action like 'collections.%' order by id
                        """)) {
            statement.setObject(1, institution);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    rows.add(new String[] {result.getString(1), result.getString(2), result.getString(3),
                            result.getString(4), result.getString(5), result.getString(6), result.getString(7),
                            result.getString(8)});
                }
            }
        }
        return rows;
    }

    // --- HTTP ---

    private static HttpResponse<String> get(String path, Member member) {
        return send("GET", path, member.token(), null);
    }

    private static HttpResponse<String> post(String path, Member member, String body) {
        return send("POST", path, member.token(), body);
    }

    private static HttpResponse<String> send(String method, String path, String token, String body) {
        HttpRequest.Builder request = HttpRequest
                .newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(30))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        if (body != null) {
            request.header("Content-Type", "application/json");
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
}
