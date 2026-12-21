package com.confia.invoicing.web;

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
import java.util.HashMap;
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
 * The five routes of the CAI ranges on the real administrative process, started through the production launcher against a
 * real PostgreSQL with the least-privilege role of the application (docs/cortes/invoicing-cai-ranges.md). Every token is
 * made by the production issuer; the accounts, the roles and the institution are seeded as the owner of the schema; every
 * test has an institution of its own.
 *
 * <p>The accountant registers; only the Super Administrator holds {@code invoicing:approve-configuration} and activates, and
 * a Super Administrator who registered is the person the dual control must stop; the administrator suspends with {@code
 * invoicing:approve} but neither registers nor activates; the cashier only reads. The CAI and the codes are inputs of the cases, never real fiscal values. Every case asserts the status, the
 * problem code, the row and the audit entries.
 */
class CaiRangeEndpointsIT extends CommittingPostgresIntegrationTest {

    private static final String RANGES = "/api/v1/invoicing/cai-ranges";
    private static final String RATE_LIMIT = "confia.web.rate-limit.";
    private static final ZoneId HONDURAS = ZoneId.of("America/Tegucigalpa");
    private static final String REASON = "{\"reason\":\"Motivo\"}";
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
    void anAccountantRegistersTheSuperAdministratorActivatesAndTheListShowsTheConsumptionWithTheDayOfHonduras()
            throws SQLException {
        Member accountant = member(StaffRole.ACCOUNTING.code());
        Member superAdmin = sameInstitution(accountant.institution(), StaffRole.SUPER_ADMIN.code());

        HttpResponse<String> registered = post(RANGES, accountant, body("A1B2C3-D4E5F6", "invoice", "001", "002", 1, 1000,
                today().minusDays(10), today().plusDays(90)));
        JsonNode range = created(registered);
        String id = range.get("id").asString();
        assertThat(registered.headers().allValues("Cache-Control")).containsExactly("no-store");
        assertThat(range.propertyNames()).containsExactly("id", "cai", "documentType", "establishmentCode",
                "emissionPointCode", "rangeFrom", "rangeTo", "currentNumber", "authorizedOn", "issuanceDeadline", "status",
                "registeredBy", "activatedBy", "activatedAt", "suspendedBy", "suspendedAt", "suspensionReason",
                "version", "createdAt", "updatedAt", "consumption");
        assertThat(range.get("status").asString()).isEqualTo("pending");
        assertThat(range.get("registeredBy").asString()).isEqualTo(accountant.account().toString());
        assertThat(range.get("activatedBy").isNull()).isTrue();
        assertThat(range.get("currentNumber").asLong()).isZero();
        assertThat(range.get("version").asLong()).isZero();
        assertThat(range.get("consumption").propertyNames()).containsExactly("total", "consumed", "remaining",
                "percentConsumed", "daysRemaining", "consumptionLevel", "deadlineLevel", "alertLevel");
        assertThat(range.get("consumption").get("total").asLong()).isEqualTo(1000);
        assertThat(range.get("consumption").get("remaining").asLong()).isEqualTo(1000);
        assertThat(range.get("consumption").get("percentConsumed").isString()).isTrue();
        assertThat(range.get("consumption").get("percentConsumed").asString()).isEqualTo("0.00");
        assertThat(range.get("consumption").get("daysRemaining").asLong()).isEqualTo(90);
        assertThat(range.get("consumption").get("alertLevel").asString()).isEqualTo("none");
        assertThat(rowOf(id)).containsEntry("status", "pending").containsEntry("current_number", "0")
                .containsEntry("registered_by", accountant.account().toString()).containsEntry("activated_by", null);

        HttpResponse<String> activated = post(RANGES + "/" + id + "/activation", superAdmin, null);
        JsonNode active = HarnessProcess.json(activated);
        assertThat(activated.statusCode()).as(activated.body()).isEqualTo(200);
        assertThat(active.get("status").asString()).isEqualTo("active");
        assertThat(active.get("activatedBy").asString()).isEqualTo(superAdmin.account().toString());
        assertThat(active.get("registeredBy").asString()).isEqualTo(accountant.account().toString());
        assertThat(active.get("version").asLong()).isEqualTo(1);
        assertThat(rowOf(id)).containsEntry("status", "active")
                .containsEntry("activated_by", superAdmin.account().toString()).containsEntry("version", "1");

        JsonNode page = HarnessProcess.json(get(RANGES, superAdmin));
        assertThat(page.get("total").asLong()).isEqualTo(1);
        assertThat(page.get("items").get(0).get("status").asString()).isEqualTo("active");
        assertThat(page.get("items").get(0).get("consumption").get("daysRemaining").asLong()).isEqualTo(90);
        assertThat(HarnessProcess.json(get(RANGES + "/" + id, accountant)).get("id").asString()).isEqualTo(id);

        List<String[]> entries = entriesOf(accountant.institution());
        assertThat(entries).extracting(entry -> entry[0]).containsExactly("invoicing.cai-range.registered",
                "invoicing.cai-range.activated");
        assertThat(entries.get(0)[1]).isEqualTo("invoicing.cai_range");
        assertThat(entries.get(0)[2]).isEqualTo(id);
        assertThat(entries.get(0)[3]).isNull();
        assertThat(entries.get(0)[4]).contains("\"cai\": \"A1B2C3-D4E5F6\"").contains("\"status\": \"pending\"")
                .contains("\"rangeFrom\": 1").contains("\"rangeTo\": 1000");
        assertThat(entries.get(0)[6]).isEqualTo(accountant.account().toString());
        assertThat(entries.get(1)[3]).contains("\"status\": \"pending\"");
        assertThat(entries.get(1)[4]).contains("\"status\": \"active\"")
                .contains("\"activatedBy\": \"" + superAdmin.account() + "\"")
                .contains("\"registeredBy\": \"" + accountant.account() + "\"");
        assertThat(entries.get(1)[6]).isEqualTo(superAdmin.account().toString());
        assertThat(entries.get(1)[7]).isEqualTo(superAdmin.account().toString());
    }

    // --- Dual control ---

    @Test
    void theRegistrantCannotActivateTheirOwnRangeAndNothingChanges() throws SQLException {
        Member accountant = member(StaffRole.ACCOUNTING.code());
        String id = created(post(RANGES, accountant, body("ABC", "invoice", "001", "001", 1, 100,
                today().minusDays(1), today().plusDays(30)))).get("id").asString();
        int entries = entriesOf(accountant.institution()).size();

        // Accounting registers but never activates: the permission is refused before the dual control is reached.
        assertProblem(post(RANGES + "/" + id + "/activation", accountant, null), 403, "forbidden");

        assertThat(rowOf(id)).containsEntry("status", "pending").containsEntry("activated_by", null)
                .containsEntry("version", "0");
        assertThat(entriesOf(accountant.institution())).hasSize(entries);
    }

    @Test
    void theSuperAdministratorWhoRegisteredCannotActivateEitherButAnotherSuperAdministratorCan() throws SQLException {
        Member first = member(StaffRole.SUPER_ADMIN.code());
        Member second = sameInstitution(first.institution(), StaffRole.SUPER_ADMIN.code());
        String id = created(post(RANGES, first, body("ABC", "invoice", "001", "001", 1, 100, today().minusDays(1),
                today().plusDays(30)))).get("id").asString();

        assertProblem(post(RANGES + "/" + id + "/activation", first, null), 403, "self-approval-forbidden");
        assertThat(post(RANGES + "/" + id + "/activation", second, null).statusCode()).isEqualTo(200);
    }

    // --- Permissions ---

    @Test
    void theCashierReadsButCannotRegisterActivateNorSuspendTheAdministratorCannotRegisterAndOnlyTheSuperAdministratorActivates() throws SQLException {
        Member accountant = member(StaffRole.ACCOUNTING.code());
        Member cashier = sameInstitution(accountant.institution(), StaffRole.CASHIER.code());
        Member administrator = sameInstitution(accountant.institution(), StaffRole.ADMINISTRATOR.code());
        Member colleague = sameInstitution(accountant.institution(), StaffRole.ACCOUNTING.code());
        String id = created(post(RANGES, accountant, body("ABC", "invoice", "001", "001", 1, 100, today().minusDays(1),
                today().plusDays(30)))).get("id").asString();
        int entries = entriesOf(accountant.institution()).size();

        assertThat(get(RANGES, cashier).statusCode()).isEqualTo(200);
        assertThat(get(RANGES + "/" + id, cashier).statusCode()).isEqualTo(200);
        assertProblem(post(RANGES, cashier, body("XYZ", "invoice", "009", "009", 1, 10, today().minusDays(1),
                today().plusDays(30))), 403, "forbidden");
        assertProblem(post(RANGES, administrator, body("XYZ", "invoice", "009", "009", 1, 10, today().minusDays(1),
                today().plusDays(30))), 403, "forbidden");
        assertProblem(post(RANGES + "/" + id + "/activation", cashier, null), 403, "forbidden");
        assertProblem(post(RANGES + "/" + id + "/suspension", cashier, REASON), 403, "forbidden");
        // Approving invoices is not approving the fiscal configuration (docs/03, section 5.3).
        assertProblem(post(RANGES + "/" + id + "/activation", administrator, null), 403, "forbidden");
        assertProblem(post(RANGES + "/" + id + "/activation", colleague, null), 403, "forbidden");

        assertThat(rangeCountOf(accountant.institution())).isEqualTo(1);
        assertThat(rowOf(id)).containsEntry("status", "pending");
        assertThat(entriesOf(accountant.institution())).hasSize(entries);
    }

    @Test
    void everyRoleButTheSuperAdministratorIsRefusedTheActivationAndOnlyTheRefusalIsRecorded() throws SQLException {
        Member accountant = member(StaffRole.ACCOUNTING.code());
        UUID institution = accountant.institution();
        String id = created(post(RANGES, accountant, range("001", "001", "invoice", 1, 100))).get("id").asString();
        List<Member> others = new ArrayList<>();
        for (StaffRole role : List.of(StaffRole.ADMINISTRATOR, StaffRole.ACCOUNTING, StaffRole.CASHIER, StaffRole.AUDITOR,
                StaffRole.ACADEMIC_COORDINATOR)) {
            others.add(sameInstitution(institution, role.code()));
        }
        Member superAdmin = sameInstitution(institution, StaffRole.SUPER_ADMIN.code());
        Map<String, String> before = rowOf(id);
        int actions = actionsOf(institution).size();

        for (Member other : others) {
            assertProblem(post(RANGES + "/" + id + "/activation", other, null), 403, "forbidden");
        }
        assertProblem(post(RANGES + "/" + id + "/activation", accountant, null), 403, "forbidden");

        assertThat(rowOf(id)).isEqualTo(before);
        List<String> added = actionsOf(institution).subList(actions, actionsOf(institution).size());
        assertThat(added).as(added.toString()).hasSize(6).allMatch(action -> action.equals("authorization.access.denied"));
        assertThat(post(RANGES + "/" + id + "/activation", superAdmin, null).statusCode()).isEqualTo(200);
        assertThat(rowOf(id)).containsEntry("status", "active").containsEntry("activated_by", superAdmin.account().toString());
        assertThat(entriesOf(institution)).extracting(entry -> entry[0]).containsExactly("invoicing.cai-range.registered",
                "invoicing.cai-range.activated");
    }

    @Test
    void theAdministratorAndAccountingStillSuspendAndTheCashierTheAuditorAndTheCoordinatorDoNot() throws SQLException {
        Member accountant = member(StaffRole.ACCOUNTING.code());
        UUID institution = accountant.institution();
        Member administrator = sameInstitution(institution, StaffRole.ADMINISTRATOR.code());
        Member colleague = sameInstitution(institution, StaffRole.ACCOUNTING.code());
        Member superAdmin = sameInstitution(institution, StaffRole.SUPER_ADMIN.code());
        List<Member> readers = List.of(sameInstitution(institution, StaffRole.CASHIER.code()),
                sameInstitution(institution, StaffRole.AUDITOR.code()),
                sameInstitution(institution, StaffRole.ACADEMIC_COORDINATOR.code()));
        String pending = created(post(RANGES, accountant, range("010", "001", "invoice", 1, 10))).get("id").asString();
        String active = created(post(RANGES, accountant, range("011", "001", "invoice", 1, 10))).get("id").asString();
        String own = created(post(RANGES, accountant, range("012", "001", "invoice", 1, 10))).get("id").asString();
        assertThat(post(RANGES + "/" + active + "/activation", superAdmin, null).statusCode()).isEqualTo(200);
        int actions = actionsOf(institution).size();

        for (Member reader : readers) {
            assertProblem(post(RANGES + "/" + pending + "/suspension", reader, REASON), 403, "forbidden");
            assertProblem(post(RANGES + "/" + active + "/suspension", reader, REASON), 403, "forbidden");
        }
        List<String> added = actionsOf(institution).subList(actions, actionsOf(institution).size());
        assertThat(added).as(added.toString()).hasSize(6).allMatch(action -> action.equals("authorization.access.denied"));
        assertThat(rowOf(pending)).containsEntry("status", "pending");
        assertThat(rowOf(active)).containsEntry("status", "active");

        assertThat(post(RANGES + "/" + pending + "/suspension", administrator, REASON).statusCode()).isEqualTo(200);
        assertThat(post(RANGES + "/" + active + "/suspension", colleague, REASON).statusCode()).isEqualTo(200);
        assertThat(post(RANGES + "/" + own + "/suspension", accountant, REASON).statusCode())
                .as("the registrant may suspend their own range: suspending is a safety control").isEqualTo(200);
        for (String id : List.of(pending, active, own)) {
            assertThat(rowOf(id)).containsEntry("status", "suspended").containsEntry("suspension_reason", "Motivo");
        }
    }

    // --- Overlap and the single active range ---

    @Test
    void aPartialOrTotalOverlapOfTheSameCombinationAnswers409WhateverTheStatusAndAnotherCombinationMayReuseTheNumbers()
            throws SQLException {
        Member accountant = member(StaffRole.ACCOUNTING.code());
        String first = created(post(RANGES, accountant, range("001", "001", "invoice", 100, 200))).get("id").asString();
        assertThat(post(RANGES + "/" + first + "/suspension", accountant, REASON).statusCode()).isEqualTo(200);
        int entries = entriesOf(accountant.institution()).size();

        for (long[] bounds : new long[][] {{100, 200}, {150, 160}, {50, 100}, {200, 300}, {1, 1000}}) {
            assertProblem(post(RANGES, accountant, range("001", "001", "invoice", bounds[0], bounds[1])), 409,
                    "cai-range-overlap");
        }

        assertThat(rangeCountOf(accountant.institution())).isEqualTo(1);
        assertThat(entriesOf(accountant.institution())).hasSize(entries);
        created(post(RANGES, accountant, range("001", "001", "invoice", 201, 300)));
        created(post(RANGES, accountant, range("002", "001", "invoice", 100, 200)));
        created(post(RANGES, accountant, range("001", "002", "invoice", 100, 200)));
        created(post(RANGES, accountant, range("001", "001", "credit_note", 100, 200)));
        assertThat(rangeCountOf(accountant.institution())).isEqualTo(5);
    }

    @Test
    void aSingleNumberRangeIsAcceptedAndOneNumberAfterAnotherDoesNotOverlap() throws SQLException {
        Member accountant = member(StaffRole.ACCOUNTING.code());

        JsonNode single = created(post(RANGES, accountant, range("001", "001", "invoice", 7, 7)));
        created(post(RANGES, accountant, range("001", "001", "invoice", 8, 8)));

        assertThat(single.get("consumption").get("total").asLong()).isEqualTo(1);
        assertThat(single.get("currentNumber").asLong()).isEqualTo(6);
        assertThat(rangeCountOf(accountant.institution())).isEqualTo(2);
    }

    @Test
    void aSecondActiveRangeOfTheSameCombinationAnswers409AndNeitherOtherCombinationsNorASuspendedFirstAreBlocked()
            throws SQLException {
        Member accountant = member(StaffRole.ACCOUNTING.code());
        Member superAdmin = sameInstitution(accountant.institution(), StaffRole.SUPER_ADMIN.code());
        String first = created(post(RANGES, accountant, range("001", "001", "invoice", 1, 100))).get("id").asString();
        String second = created(post(RANGES, accountant, range("001", "001", "invoice", 101, 200))).get("id").asString();
        String otherPoint = created(post(RANGES, accountant, range("001", "002", "invoice", 1, 100))).get("id").asString();
        assertThat(post(RANGES + "/" + first + "/activation", superAdmin, null).statusCode()).isEqualTo(200);
        int entries = entriesOf(accountant.institution()).size();

        assertProblem(post(RANGES + "/" + second + "/activation", superAdmin, null), 409, "cai-range-active-exists");

        assertThat(rowOf(second)).containsEntry("status", "pending").containsEntry("version", "0");
        assertThat(entriesOf(accountant.institution())).hasSize(entries);
        assertThat(post(RANGES + "/" + otherPoint + "/activation", superAdmin, null).statusCode()).isEqualTo(200);
        assertThat(post(RANGES + "/" + first + "/suspension", superAdmin, REASON).statusCode()).isEqualTo(200);
        assertThat(post(RANGES + "/" + second + "/activation", superAdmin, null).statusCode()).isEqualTo(200);
    }

    @Test
    void twoActivationsOfTheSameCombinationAtTheSameInstantLeaveExactlyOneActive() throws Exception {
        Member accountant = member(StaffRole.ACCOUNTING.code());
        Member superAdmin = sameInstitution(accountant.institution(), StaffRole.SUPER_ADMIN.code());
        String first = created(post(RANGES, accountant, range("001", "001", "invoice", 1, 100))).get("id").asString();
        String second = created(post(RANGES, accountant, range("001", "001", "invoice", 101, 200))).get("id").asString();

        List<Integer> statuses = concurrently(
                () -> post(RANGES + "/" + first + "/activation", superAdmin, null).statusCode(),
                () -> post(RANGES + "/" + second + "/activation", superAdmin, null).statusCode());

        assertThat(statuses).containsExactlyInAnyOrder(200, 409);
        assertThat(countOf("select count(*) from invoicing_cai_range where institution_id = ? and status = 'active'",
                accountant.institution())).isEqualTo(1);
        assertThat(entriesOf(accountant.institution()).stream().filter(entry -> entry[0].endsWith("activated")))
                .hasSize(1);
    }

    @Test
    void twoOverlappingRegistrationsAtTheSameInstantLeaveExactlyOne() throws Exception {
        Member accountant = member(StaffRole.ACCOUNTING.code());

        List<Integer> statuses = concurrently(
                () -> post(RANGES, accountant, range("001", "001", "invoice", 1, 100)).statusCode(),
                () -> post(RANGES, accountant, range("001", "001", "invoice", 50, 150)).statusCode());

        assertThat(statuses).containsExactlyInAnyOrder(201, 409);
        assertThat(rangeCountOf(accountant.institution())).isEqualTo(1);
        assertThat(entriesOf(accountant.institution())).hasSize(1);
    }

    // --- The deadline and the day of Honduras ---

    @Test
    void anOverdueRangeCannotBeActivatedAndShowsExpiredWhileOneWhoseDeadlineIsTodayStillCan() throws SQLException {
        Member accountant = member(StaffRole.ACCOUNTING.code());
        Member superAdmin = sameInstitution(accountant.institution(), StaffRole.SUPER_ADMIN.code());
        LocalDate today = today();
        JsonNode overdueRange = created(post(RANGES, accountant, bodyOf("001", "001", "invoice", 1, 10,
                today.minusDays(30), today.minusDays(1))));
        String overdue = overdueRange.get("id").asString();
        String lastDay = created(post(RANGES, accountant, bodyOf("001", "001", "invoice", 11, 20, today.minusDays(30),
                today))).get("id").asString();
        int entries = entriesOf(accountant.institution()).size();

        assertThat(overdueRange.get("status").asString()).as("shown expired, stored pending").isEqualTo("expired");
        assertThat(overdueRange.get("consumption").get("daysRemaining").asLong()).isZero();
        assertThat(overdueRange.get("consumption").get("alertLevel").asString()).isEqualTo("none");
        assertProblem(post(RANGES + "/" + overdue + "/activation", superAdmin, null), 409, "cai-range-expired");
        assertThat(rowOf(overdue)).containsEntry("status", "pending");
        assertThat(entriesOf(accountant.institution())).hasSize(entries);

        JsonNode active = HarnessProcess.json(post(RANGES + "/" + lastDay + "/activation", superAdmin, null));
        assertThat(active.get("status").asString()).isEqualTo("active");
        assertThat(active.get("consumption").get("daysRemaining").asLong()).isZero();
        assertThat(active.get("consumption").get("alertLevel").asString()).isEqualTo("critical");
    }

    @Test
    void theListFiltersByTheStatusItShowsPagesAndRefusesAnAbsurdSizeAnUnknownStatusAndAnUnknownSort()
            throws SQLException {
        Member accountant = member(StaffRole.ACCOUNTING.code());
        Member superAdmin = sameInstitution(accountant.institution(), StaffRole.SUPER_ADMIN.code());
        LocalDate today = today();
        String pending = created(post(RANGES, accountant, bodyOf("001", "001", "invoice", 1, 10, today.minusDays(5),
                today.plusDays(200)))).get("id").asString();
        String active = created(post(RANGES, accountant, bodyOf("001", "001", "invoice", 11, 20, today.minusDays(5),
                today.plusDays(100)))).get("id").asString();
        String overdue = created(post(RANGES, accountant, bodyOf("001", "001", "invoice", 21, 30, today.minusDays(50),
                today.minusDays(2)))).get("id").asString();
        String suspended = created(post(RANGES, accountant, bodyOf("001", "001", "invoice", 31, 40, today.minusDays(5),
                today.plusDays(300)))).get("id").asString();
        post(RANGES + "/" + active + "/activation", superAdmin, null);
        post(RANGES + "/" + suspended + "/suspension", superAdmin, REASON);

        assertThat(idsOf(get(RANGES, superAdmin))).containsExactly(overdue, active, pending, suspended);
        assertThat(idsOf(get(RANGES + "?sort=issuanceDeadline,desc", superAdmin)))
                .containsExactly(suspended, pending, active, overdue);
        assertThat(idsOf(get(RANGES + "?status=pending", superAdmin))).containsExactly(pending);
        assertThat(idsOf(get(RANGES + "?status=active", superAdmin))).containsExactly(active);
        assertThat(idsOf(get(RANGES + "?status=expired", superAdmin))).containsExactly(overdue);
        assertThat(idsOf(get(RANGES + "?status=suspended", superAdmin))).containsExactly(suspended);
        assertThat(idsOf(get(RANGES + "?status=exhausted", superAdmin))).isEmpty();
        JsonNode second = HarnessProcess.json(get(RANGES + "?page=1&size=3", superAdmin));
        assertThat(second.get("items")).hasSize(1);
        assertThat(second.get("total").asLong()).isEqualTo(4);
        assertThat(second.get("page").asInt()).isEqualTo(1);
        assertThat(second.get("size").asInt()).isEqualTo(3);
        assertProblem(get(RANGES + "?size=201", superAdmin), 400, "validation-failed");
        assertProblem(get(RANGES + "?size=0", superAdmin), 400, "validation-failed");
        assertProblem(get(RANGES + "?page=-1", superAdmin), 400, "validation-failed");
        assertProblem(get(RANGES + "?status=bogus", superAdmin), 400, "validation-failed");
        assertProblem(get(RANGES + "?sort=cai", superAdmin), 400, "validation-failed");
    }

    // --- Consumption and the alert levels over the API ---

    @Test
    void theConsumptionAndTheLevelCountTheNumbersUsedAndTheDaysLeftAtTheThresholds() throws SQLException {
        Member accountant = member(StaffRole.ACCOUNTING.code());
        LocalDate today = today();
        // The issuance cut does not exist yet: the numbers used are advanced here as the owner of the schema would.
        String id = created(post(RANGES, accountant, bodyOf("001", "001", "invoice", 1, 1000, today.minusDays(5),
                today.plusDays(60)))).get("id").asString();
        assertThat(levelsOf(id, accountant)).containsExactly("informative", "none", "informative");

        setCurrentNumber(accountant.institution(), id, 700);
        JsonNode seventy = HarnessProcess.json(get(RANGES + "/" + id, accountant)).get("consumption");
        assertThat(seventy.get("consumed").asLong()).isEqualTo(700);
        assertThat(seventy.get("remaining").asLong()).isEqualTo(300);
        assertThat(seventy.get("percentConsumed").asString()).isEqualTo("70.00");
        assertThat(levelsOf(id, accountant)).containsExactly("informative", "informative", "informative");
        setCurrentNumber(accountant.institution(), id, 850);
        assertThat(levelsOf(id, accountant)).containsExactly("warning", "warning", "informative");
        setCurrentNumber(accountant.institution(), id, 950);
        assertThat(levelsOf(id, accountant)).containsExactly("critical", "critical", "informative");
        setCurrentNumber(accountant.institution(), id, 1000);
        JsonNode full = HarnessProcess.json(get(RANGES + "/" + id, accountant)).get("consumption");
        assertThat(full.get("percentConsumed").asString()).isEqualTo("100.00");
        assertThat(full.get("remaining").asLong()).isZero();
        assertThat(full.get("alertLevel").asString()).isEqualTo("critical");
    }

    // --- Validation ---

    @Test
    void aBadBodyAnswers400AndLeavesNoRowNorEntry() throws SQLException {
        Member accountant = member(StaffRole.ACCOUNTING.code());
        LocalDate from = today().minusDays(10);
        LocalDate to = today().plusDays(90);
        String head = "{\"cai\":\"ABC\",\"documentType\":\"invoice\",\"establishmentCode\":\"001\","
                + "\"emissionPointCode\":\"001\",";

        List<String> bad = List.of(
                bodyOf("001", "001", "invoice", 10, 9, from, to),
                bodyOf("001", "001", "invoice", 0, 9, from, to),
                bodyOf("001", "001", "invoice", 1, 9_007_199_254_740_992L, from, to),
                bodyOf("001", "001", "invoice", 1, 9, from, from),
                bodyOf("001", "001", "invoice", 1, 9, from, from.minusDays(1)),
                bodyOf("001", "001", "invoice", 1, 9, LocalDate.of(1999, 12, 31), to),
                bodyOf("001", "001", "invoice", 1, 9, from, LocalDate.of(2101, 1, 1)),
                bodyOf("001", "001", "factura", 1, 9, from, to),
                bodyOf("001", "001", "INVOICE", 1, 9, from, to),
                bodyOf("0 1", "001", "invoice", 1, 9, from, to),
                bodyOf("001", "", "invoice", 1, 9, from, to),
                bodyOf("0".repeat(11), "001", "invoice", 1, 9, from, to),
                body("A B", "invoice", "001", "001", 1, 9, from, to),
                body("", "invoice", "001", "001", 1, 9, from, to),
                body("A".repeat(51), "invoice", "001", "001", 1, 9, from, to),
                head + "\"rangeFrom\":1,\"rangeTo\":9,\"authorizedOn\":\"" + from + "\"}",
                head + "\"rangeFrom\":1,\"rangeTo\":9,\"authorizedOn\":\"31/12/2026\",\"issuanceDeadline\":\"" + to + "\"}",
                "{\"cai\":123,\"documentType\":\"invoice\",\"establishmentCode\":\"001\",\"emissionPointCode\":\"001\","
                        + "\"rangeFrom\":1,\"rangeTo\":9,\"authorizedOn\":\"" + from + "\",\"issuanceDeadline\":\"" + to + "\"}",
                head + "\"rangeFrom\":\"uno\",\"rangeTo\":9,\"authorizedOn\":\"" + from + "\",\"issuanceDeadline\":\"" + to
                        + "\"}",
                // A whole number travels as a JSON integer: no fraction, no text and no boolean is coerced into one.
                head + "\"rangeFrom\":1.9,\"rangeTo\":9,\"authorizedOn\":\"" + from + "\",\"issuanceDeadline\":\"" + to
                        + "\"}",
                head + "\"rangeFrom\":1.0,\"rangeTo\":9,\"authorizedOn\":\"" + from + "\",\"issuanceDeadline\":\"" + to
                        + "\"}",
                head + "\"rangeFrom\":1,\"rangeTo\":\"21\",\"authorizedOn\":\"" + from + "\",\"issuanceDeadline\":\""
                        + to + "\"}",
                head + "\"rangeFrom\":true,\"rangeTo\":9,\"authorizedOn\":\"" + from + "\",\"issuanceDeadline\":\"" + to
                        + "\"}",
                head + "\"rangeFrom\":1,\"rangeTo\":1e3,\"authorizedOn\":\"" + from + "\",\"issuanceDeadline\":\"" + to
                        + "\"}",
                head + "\"rangeFrom\":1,\"rangeTo\":9,\"authorizedOn\":\"" + from + "\",\"issuanceDeadline\":\"" + to
                        + "\",\"status\":\"active\"}",
                "{}", "[]", "no es json");
        for (String request : bad) {
            assertProblem(post(RANGES, accountant, request), 400, "validation-failed");
        }

        assertThat(rangeCountOf(accountant.institution())).isZero();
        assertThat(entriesOf(accountant.institution())).isEmpty();
    }

    @Test
    void aBoundTravelsOnlyAsAJsonIntegerInsideLongAndAValidBodyInAnyLayoutStillRegisters() throws SQLException {
        Member accountant = member(StaffRole.ACCOUNTING.code());
        List<String[]> bad = List.of(
                new String[] {"1.9", "9"}, new String[] {"1.0", "9"}, new String[] {"\"21\"", "30"},
                new String[] {"\"1\"", "9"}, new String[] {"true", "9"}, new String[] {"false", "9"},
                new String[] {"1e3", "2000"}, new String[] {"1E0", "9"}, new String[] {"1.5e1", "20"},
                new String[] {"[1]", "9"}, new String[] {"{\"v\":1}", "9"}, new String[] {"\" 1\"", "9"},
                new String[] {"\"\"", "9"}, new String[] {"null", "9"}, new String[] {"9223372036854775808", "9"},
                new String[] {"-9223372036854775809", "9"}, new String[] {"99999999999999999999999", "9"},
                new String[] {"1", "9.0"}, new String[] {"1", "\"21\""}, new String[] {"1", "true"},
                new String[] {"1", "1e3"}, new String[] {"1", "18446744073709551616"}, new String[] {"1", "null"},
                new String[] {"1", "[9]"}, new String[] {"-0", "9"}, new String[] {"1", "-0.0"});
        for (String[] bounds : bad) {
            HttpResponse<String> response = post(RANGES, accountant, boundsBody(bounds[0], bounds[1]));
            assertProblem(response, 400, "validation-failed");
            assertThat(response.body()).as("from=%s to=%s", bounds[0], bounds[1])
                    .doesNotContain("Exception", "tools.jackson", "java.");
        }
        assertThat(rangeCountOf(accountant.institution())).isZero();
        assertThat(entriesOf(accountant.institution())).isEmpty();

        JsonNode widest = created(post(RANGES, accountant, boundsBody("1", "9007199254740991")));
        assertThat(widest.get("rangeTo").asLong()).isEqualTo(9_007_199_254_740_991L);
        Member other = member(StaffRole.ACCOUNTING.code());
        String spaced = "{ \"cai\" : \"ABC\" , \"documentType\":\"invoice\",\"establishmentCode\":\"001\","
                + "\"emissionPointCode\":\"001\", \"rangeTo\" : 21 , \"rangeFrom\" :\n 5 ,\"authorizedOn\":\""
                + today().minusDays(1) + "\",\"issuanceDeadline\":\"" + today().plusDays(30) + "\"}";
        JsonNode laidOut = created(post(RANGES, other, spaced));
        assertThat(laidOut.get("rangeFrom").asLong()).isEqualTo(5);
        assertThat(laidOut.get("rangeTo").asLong()).isEqualTo(21);
        assertThat(rowOf(laidOut.get("id").asString())).containsEntry("current_number", "4")
                .containsEntry("status", "pending").containsEntry("version", "0");
        assertThat(entriesOf(other.institution())).hasSize(1);
    }

    private static String boundsBody(String from, String to) {
        return "{\"cai\":\"ABC\",\"documentType\":\"invoice\",\"establishmentCode\":\"001\",\"emissionPointCode\":\"001\","
                + "\"rangeFrom\":" + from + ",\"rangeTo\":" + to + ",\"authorizedOn\":\"" + today().minusDays(1)
                + "\",\"issuanceDeadline\":\"" + today().plusDays(30) + "\"}";
    }

    // --- Suspension ---

    @Test
    void anAdministratorSuspendsAnActiveRangeWithAReasonAndTheRowAndTheEntryRecordWhoWhenAndWhy() throws SQLException {
        Member accountant = member(StaffRole.ACCOUNTING.code());
        Member administrator = sameInstitution(accountant.institution(), StaffRole.ADMINISTRATOR.code());
        Member superAdmin = sameInstitution(accountant.institution(), StaffRole.SUPER_ADMIN.code());
        String id = created(post(RANGES, accountant, range("001", "001", "invoice", 1, 100))).get("id").asString();
        post(RANGES + "/" + id + "/activation", superAdmin, null);

        HttpResponse<String> response = post(RANGES + "/" + id + "/suspension", administrator,
                "{\"reason\":\"  CAI revocado por el SAR  \"}");

        JsonNode suspended = HarnessProcess.json(response);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        assertThat(suspended.get("status").asString()).isEqualTo("suspended");
        assertThat(suspended.get("suspendedBy").asString()).isEqualTo(administrator.account().toString());
        assertThat(suspended.get("suspensionReason").asString()).isEqualTo("CAI revocado por el SAR");
        assertThat(suspended.get("activatedBy").asString()).as("the activation stays in the record")
                .isEqualTo(superAdmin.account().toString());
        assertThat(suspended.get("version").asLong()).isEqualTo(2);
        assertThat(rowOf(id)).containsEntry("status", "suspended").containsEntry("suspension_reason",
                "CAI revocado por el SAR");
        List<String[]> entries = entriesOf(accountant.institution());
        assertThat(entries).extracting(entry -> entry[0]).containsExactly("invoicing.cai-range.registered",
                "invoicing.cai-range.activated", "invoicing.cai-range.suspended");
        assertThat(entries.get(2)[3]).contains("\"status\": \"active\"");
        assertThat(entries.get(2)[4]).contains("\"status\": \"suspended\"")
                .contains("\"suspendedBy\": \"" + administrator.account() + "\"");
        assertThat(entries.get(2)[5]).isEqualTo("CAI revocado por el SAR");
        assertThat(entries.get(2)[6]).isEqualTo(administrator.account().toString());
    }

    @Test
    void aBlankReasonASecondSuspensionAndTheActivationOfASuspendedRangeAreRefusedAndWriteNothing() throws SQLException {
        Member accountant = member(StaffRole.ACCOUNTING.code());
        Member administrator = sameInstitution(accountant.institution(), StaffRole.ADMINISTRATOR.code());
        Member superAdmin = sameInstitution(accountant.institution(), StaffRole.SUPER_ADMIN.code());
        String id = created(post(RANGES, accountant, range("001", "001", "invoice", 1, 100))).get("id").asString();
        int entries = entriesOf(accountant.institution()).size();

        assertProblem(post(RANGES + "/" + id + "/suspension", administrator, "{\"reason\":\"   \"}"), 400,
                "validation-failed");
        assertProblem(post(RANGES + "/" + id + "/suspension", administrator, "{}"), 400, "validation-failed");
        assertProblem(post(RANGES + "/" + id + "/suspension", administrator,
                "{\"reason\":\"" + "x".repeat(501) + "\"}"), 400, "validation-failed");
        assertProblem(post(RANGES + "/" + id + "/suspension", administrator, "{\"reason\":\"a\\nb\"}"), 400,
                "validation-failed");
        assertThat(rowOf(id)).containsEntry("status", "pending");
        assertThat(entriesOf(accountant.institution())).hasSize(entries);

        assertThat(post(RANGES + "/" + id + "/suspension", administrator, REASON).statusCode()).isEqualTo(200);
        entries = entriesOf(accountant.institution()).size();
        assertProblem(post(RANGES + "/" + id + "/suspension", administrator, "{\"reason\":\"Otra vez\"}"), 409,
                "invalid-cai-range-state");
        assertProblem(post(RANGES + "/" + id + "/activation", superAdmin, null), 409, "invalid-cai-range-state");
        assertThat(rowOf(id)).containsEntry("status", "suspended").containsEntry("suspension_reason", "Motivo")
                .containsEntry("version", "1");
        assertThat(entriesOf(accountant.institution())).hasSize(entries);
    }

    @Test
    void anActiveRangeCannotBeActivatedAgain() throws SQLException {
        Member accountant = member(StaffRole.ACCOUNTING.code());
        Member superAdmin = sameInstitution(accountant.institution(), StaffRole.SUPER_ADMIN.code());
        String id = created(post(RANGES, accountant, range("001", "001", "invoice", 1, 100))).get("id").asString();
        post(RANGES + "/" + id + "/activation", superAdmin, null);
        int entries = entriesOf(accountant.institution()).size();

        assertProblem(post(RANGES + "/" + id + "/activation", superAdmin, null), 409, "invalid-cai-range-state");

        assertThat(rowOf(id)).containsEntry("version", "1");
        assertThat(entriesOf(accountant.institution())).hasSize(entries);
    }

    // --- Isolation ---

    @Test
    void aUserOfAnotherInstitutionNeverSeesNorActivatesNorSuspendsTheRangesOfThisOneAndTheNumbersMayBeReused()
            throws SQLException {
        Member mine = member(StaffRole.ACCOUNTING.code());
        Member theirs = member(StaffRole.SUPER_ADMIN.code());
        String id = created(post(RANGES, mine, range("001", "001", "invoice", 1, 100))).get("id").asString();

        JsonNode theirPage = HarnessProcess.json(get(RANGES, theirs));
        assertThat(theirPage.get("total").asLong()).isZero();
        assertThat(theirPage.get("items")).isEmpty();
        assertProblem(get(RANGES + "/" + id, theirs), 404, "resource-not-found");
        assertProblem(post(RANGES + "/" + id + "/activation", theirs, null), 404, "resource-not-found");
        assertProblem(post(RANGES + "/" + id + "/suspension", theirs, "{\"reason\":\"Robada\"}"), 404,
                "resource-not-found");
        assertProblem(get(RANGES + "/" + UUID.randomUUID(), mine), 404, "resource-not-found");

        assertThat(rowOf(id)).containsEntry("status", "pending").containsEntry("version", "0");
        assertThat(entriesOf(theirs.institution())).isEmpty();
        created(post(RANGES, theirs, range("001", "001", "invoice", 1, 100)));
        assertThat(rangeCountOf(mine.institution())).isEqualTo(1);
        assertThat(rangeCountOf(theirs.institution())).isEqualTo(1);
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

    private static String body(String cai, String type, String establishment, String point, long from, long to,
            LocalDate authorizedOn, LocalDate deadline) {
        return "{\"cai\":\"" + cai + "\",\"documentType\":\"" + type + "\",\"establishmentCode\":\"" + establishment
                + "\",\"emissionPointCode\":\"" + point + "\",\"rangeFrom\":" + from + ",\"rangeTo\":" + to
                + ",\"authorizedOn\":\"" + authorizedOn + "\",\"issuanceDeadline\":\"" + deadline + "\"}";
    }

    private static String bodyOf(String establishment, String point, String type, long from, long to,
            LocalDate authorizedOn, LocalDate deadline) {
        return body("ABC-123", type, establishment, point, from, to, authorizedOn, deadline);
    }

    /** A valid body with a month of validity left for the combination and numbers. */
    private static String range(String establishment, String point, String type, long from, long to) {
        return bodyOf(establishment, point, type, from, to, today().minusDays(1), today().plusDays(30));
    }

    private static JsonNode created(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(201);
        return HarnessProcess.json(response);
    }

    private static List<String> idsOf(HttpResponse<String> response) {
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        List<String> ids = new ArrayList<>();
        HarnessProcess.json(response).get("items").forEach(item -> ids.add(item.get("id").asString()));
        return ids;
    }

    /** The overall, the by-consumption and the by-deadline levels of a range. */
    private static List<String> levelsOf(String id, Member member) {
        JsonNode consumption = HarnessProcess.json(get(RANGES + "/" + id, member)).get("consumption");
        return List.of(consumption.get("alertLevel").asString(), consumption.get("consumptionLevel").asString(),
                consumption.get("deadlineLevel").asString());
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

    // --- Reading and arranging the database as the superuser of the container ---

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

    private static long rangeCountOf(UUID institution) throws SQLException {
        return countOf("select count(*) from invoicing_cai_range where institution_id = ?", institution);
    }

    /** The columns of a row that a case asserts, as text; a null column is a null. */
    private static Map<String, String> rowOf(String id) throws SQLException {
        try (Connection connection = SharedPostgresContainer.connectionAs("postgres");
                PreparedStatement statement = connection.prepareStatement("""
                        select status, current_number::text, version::text, registered_by::text, activated_by::text,
                               suspension_reason
                          from invoicing_cai_range where id = ?
                        """)) {
            statement.setObject(1, UUID.fromString(id));
            try (ResultSet result = statement.executeQuery()) {
                assertThat(result.next()).as("the row exists").isTrue();
                Map<String, String> row = new HashMap<>();
                row.put("status", result.getString(1));
                row.put("current_number", result.getString(2));
                row.put("version", result.getString(3));
                row.put("registered_by", result.getString(4));
                row.put("activated_by", result.getString(5));
                row.put("suspension_reason", result.getString(6));
                return row;
            }
        }
    }

    /** What the issuance cut will do: advances the last number used. The owner may; the application role cannot yet. */
    private static void setCurrentNumber(UUID institution, String id, long number) throws SQLException {
        try (Connection owner = StaffRoleFixtures.ownerTransaction(institution);
                PreparedStatement statement = owner.prepareStatement(
                        "update invoicing_cai_range set current_number = ? where id = ?")) {
            statement.setLong(1, number);
            statement.setObject(2, UUID.fromString(id));
            statement.executeUpdate();
            owner.commit();
        }
    }

    /** Every action the audit log holds for the institution, refusals included, in order. */
    private static List<String> actionsOf(UUID institution) throws SQLException {
        List<String> rows = new ArrayList<>();
        try (Connection connection = SharedPostgresContainer.connectionAs("postgres");
                PreparedStatement statement = connection.prepareStatement(
                        "select action from shared_audit_log where institution_id = ? order by id")) {
            statement.setObject(1, institution);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    rows.add(result.getString(1));
                }
            }
        }
        return rows;
    }

    /** action, entity type, entity id, before, after, reason, actor, approver of every entry of invoicing, oldest first. */
    private static List<String[]> entriesOf(UUID institution) throws SQLException {
        List<String[]> rows = new ArrayList<>();
        try (Connection connection = SharedPostgresContainer.connectionAs("postgres");
                PreparedStatement statement = connection.prepareStatement("""
                        select action, entity_type, entity_id, before_value::text, after_value::text, reason,
                               actor_id::text, approver_id::text
                          from shared_audit_log
                         where institution_id = ? and action like 'invoicing.%' order by id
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
