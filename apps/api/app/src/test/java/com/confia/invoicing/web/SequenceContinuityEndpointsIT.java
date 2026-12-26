package com.confia.invoicing.web;

import static com.confia.shared.web.harness.ProblemAssertions.assertProblem;
import static org.assertj.core.api.Assertions.assertThat;

import com.confia.bootstrap.AdminProcessLauncher;
import com.confia.invoicing.InvoicingFixture;
import com.confia.invoicing.application.InvoiceView;
import com.confia.invoicing.application.InvoiceVoidRequestView;
import com.confia.shared.security.AuthenticatedActor;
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
 * The two routes of the fiscal sequence continuity report on the real administrative process, started through the production
 * launcher against a real PostgreSQL with the least-privilege role of the application (docs/cortes/invoicing-sequence-continuity.md).
 * Tokens are made by the production issuer; the institution, its invoices, its voids and its ranges are seeded by {@link
 * InvoicingFixture}, and the counter that no use case can move ahead is moved by hand as the superuser. Each case asserts the status,
 * the problem code and the body. Every fiscal value is PROVISIONAL (risk R02).
 */
class SequenceContinuityEndpointsIT extends InvoicingFixture {

    private static final String REPORT = "/api/v1/invoicing/sequence-continuity";
    private static final String RATE_LIMIT = "confia.web.rate-limit.";
    private static final String TEXT = "El nombre del receptor se digito mal en la factura";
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
                        MASTER_KEY_PROPERTY, MASTER_KEY_BASE64,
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

    private String tokenOf(AuthenticatedActor actor) {
        return tokenOf(actor.institutionId(), actor.accountId());
    }

    private String token(UUID institution, String roleCode) throws SQLException {
        UUID account = UUID.randomUUID();
        StaffRoleFixtures.committed(institution, account, roleCode);
        return tokenOf(institution, account);
    }

    private String tokenOf(UUID institution, UUID account) {
        UUID family = UUID.randomUUID();
        Instant created = Instant.now().truncatedTo(ChronoUnit.SECONDS).minus(Duration.ofMinutes(5));
        transactionRunner().execute(new SecurityContext("", "system", institution.toString(), UUID.randomUUID().toString()),
                () -> dsl.execute("""
                        insert into identity_refresh_token_family
                            (institution_id, id, account_id, second_factor_verified,
                             user_agent_fingerprint, created_at, last_used_at, absolute_expires_at)
                        values (?, ?, ?, true, ?, cast(? as timestamptz), cast(? as timestamptz),
                                cast(? as timestamptz))
                        """, institution, family, account,
                        com.confia.identity.domain.UserAgentFingerprint.of("agente-uno").value(), created.toString(),
                        created.toString(), created.plus(Duration.ofHours(12)).toString()));
        return new AccessTokenIssuer(jws, Clock.fixed(Instant.now().truncatedTo(ChronoUnit.SECONDS), ZoneOffset.UTC))
                .issueAccess(account, institution, family,
                        Set.of(AuthenticationMethod.PASSWORD, AuthenticationMethod.ONE_TIME_PASSWORD))
                .compact();
    }

    private static HttpResponse<String> get(String path, String token) {
        return send("GET", path, token);
    }

    private static HttpResponse<String> send(String method, String path, String token) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(30)).method(method, HttpRequest.BodyPublishers.noBody());
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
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

    private UUID invoiceRange(Pay pay) throws SQLException {
        return UUID.fromString(text(pay, "select id from invoicing_cai_range where institution_id = ? and document_type = 'invoice' "
                + "order by range_from limit 1", pay.institution()));
    }

    private InvoiceView invoiceOf(Pay pay, int student) {
        return issueInvoice().issue(pay.cashier(), request(), "inv-" + UUID.randomUUID(), cashPaymentOf(pay, student, "1650.00").id(),
                EST, POINT);
    }

    private static JsonNode rangeRow(HttpResponse<String> response, UUID range) {
        for (JsonNode item : HarnessProcess.json(response).get("items")) {
            if (item.get("id").asString().equals(range.toString())) {
                return item;
            }
        }
        throw new AssertionError("range " + range + " is not in " + response.body());
    }

    @Test
    void anAccountantReadsTheListWithTheFiguresOfEachRangeAndTheDetailWithTheVoidedNumberAndItsDecision() throws SQLException {
        Pay pay = seedInvoicing(2);
        UUID notes = activeNoteRange(pay, EST, POINT, 1, 1000, today().plusDays(300));
        InvoiceView first = invoiceOf(pay, 0);
        invoiceOf(pay, 1);
        InvoiceVoidRequestView asked = requestInvoiceVoid().request(pay.accountant(), request(), "ask-1", first.id(),
                "receiver_data_error", TEXT);
        decideInvoiceVoid().approve(pay.administrator(), request(), "dec-1", asked.id());
        UUID range = invoiceRange(pay);
        String accountant = tokenOf(pay.accountant());

        HttpResponse<String> list = get(REPORT, accountant);

        assertThat(list.statusCode()).isEqualTo(200);
        JsonNode body = HarnessProcess.json(list);
        assertThat(body.get("total").asInt()).isEqualTo(2);
        assertThat(body.get("page").asInt()).isZero();
        assertThat(body.get("size").asInt()).isEqualTo(50);
        JsonNode row = rangeRow(list, range);
        assertThat(row.get("documentType").asString()).isEqualTo("invoice");
        assertThat(row.get("status").asString()).isEqualTo("active");
        assertThat(row.get("rangeFrom").asLong()).isOne();
        assertThat(row.get("rangeTo").asLong()).isEqualTo(1000);
        assertThat(row.get("currentNumber").asLong()).isEqualTo(2);
        assertThat(row.get("issued").asLong()).isEqualTo(2);
        assertThat(row.get("inForce").asLong()).isOne();
        assertThat(row.get("voided").asLong()).isOne();
        assertThat(row.get("justifiedVoided").asLong()).isOne();
        assertThat(row.get("voidedWithoutDecision").asLong()).isZero();
        assertThat(row.get("missingNumbers").asLong()).isZero();
        assertThat(row.get("unjustifiedGaps").asLong()).isZero();
        assertThat(row.get("hasIntegrityDefect").asBoolean()).isFalse();
        assertThat(row.get("availableNumbers").asLong()).isEqualTo(998);
        assertThat(row.get("unusedNumbers").asLong()).isZero();
        assertThat(rangeRow(list, notes).get("documentType").asString()).isEqualTo("credit_note");

        HttpResponse<String> detail = get(REPORT + "/" + range, accountant);

        assertThat(detail.statusCode()).isEqualTo(200);
        JsonNode d = HarnessProcess.json(detail);
        assertThat(d.get("range").get("unjustifiedGaps").asLong()).isZero();
        assertThat(d.get("gapIntervals")).isEmpty();
        assertThat(d.get("gapIntervalsTruncated").asBoolean()).isFalse();
        assertThat(d.get("voidedNumbers").get("total").asLong()).isOne();
        JsonNode voided = d.get("voidedNumbers").get("items").get(0);
        assertThat(voided.get("documentId").asString()).isEqualTo(first.id().toString());
        assertThat(voided.get("sequenceNumber").asLong()).isOne();
        assertThat(voided.get("documentNumber").asString()).isEqualTo("001-002-01-00000001");
        assertThat(voided.get("justified").asBoolean()).isTrue();
        assertThat(voided.get("decision").get("decidedBy").asString()).isEqualTo(pay.administrator().accountId().toString());
        assertThat(voided.get("decision").get("reasonCode").asString()).isEqualTo("receiver_data_error");
        assertThat(voided.get("decision").has("decidedAt")).isTrue();
        assertThat(detail.body()).as("the text of the reason never leaves").doesNotContain(TEXT).doesNotContain("reasonText");
    }

    @Test
    void aCounterMovedAheadByHandShowsAsAnUnjustifiedGapWithItsIntervalAndAVoidWithoutDecisionShowsAsNotJustified()
            throws SQLException {
        Pay pay = seedInvoicing(2);
        InvoiceView first = invoiceOf(pay, 0);
        invoiceOf(pay, 1);
        UUID range = invoiceRange(pay);
        seedAsSuperuser(1, "update invoicing_cai_range set current_number = current_number + 3 where institution_id = ? and id = ?",
                pay.institution(), range);
        seedAsSuperuser(1, "update invoicing_fiscal_document set status = 'voided' where institution_id = ? and id = ?",
                pay.institution(), first.id());
        String auditor = token(pay.institution(), "auditor");

        JsonNode d = HarnessProcess.json(get(REPORT + "/" + range, auditor));

        assertThat(d.get("range").get("missingNumbers").asLong()).isEqualTo(3);
        assertThat(d.get("range").get("voidedWithoutDecision").asLong()).isOne();
        assertThat(d.get("range").get("unjustifiedGaps").asLong()).isEqualTo(4);
        assertThat(d.get("range").get("hasIntegrityDefect").asBoolean()).isTrue();
        assertThat(d.get("gapIntervals")).hasSize(1);
        assertThat(d.get("gapIntervals").get(0).get("from").asLong()).isEqualTo(3);
        assertThat(d.get("gapIntervals").get(0).get("to").asLong()).isEqualTo(5);
        assertThat(d.get("gapIntervals").get(0).get("count").asLong()).isEqualTo(3);
        JsonNode voided = d.get("voidedNumbers").get("items").get(0);
        assertThat(voided.get("justified").asBoolean()).isFalse();
        assertThat(voided.has("decision")).as("no decision to show").isFalse();
    }

    @Test
    void reportingReadAndInvoicingExportAreNeededAndTheCredentialIsRequired() throws SQLException {
        Pay pay = seedInvoicing(1);
        UUID range = invoiceRange(pay);
        String coordinator = token(pay.institution(), "academic_coordinator");
        String cashier = tokenOf(pay.cashier());

        assertProblem(get(REPORT, coordinator), 403, "forbidden");
        assertProblem(get(REPORT + "/" + range, coordinator), 403, "forbidden");
        assertProblem(get(REPORT, cashier), 403, "forbidden");
        assertProblem(get(REPORT + "/" + range, cashier), 403, "forbidden");
        assertProblem(get(REPORT, null), 401, "authentication-required");
        assertProblem(get(REPORT + "/" + range, null), 401, "authentication-required");
        assertThat(get(REPORT, tokenOf(pay.accountant())).statusCode()).as("accounting holds both").isEqualTo(200);
        assertThat(get(REPORT, token(pay.institution(), "super_admin")).statusCode()).isEqualTo(200);
        assertThat(get(REPORT, token(pay.institution(), "auditor")).statusCode()).isEqualTo(200);
        assertThat(get(REPORT, token(pay.institution(), "administrator")).statusCode()).isEqualTo(200);
        assertProblem(send("POST", REPORT, tokenOf(pay.accountant())), 403, "forbidden");
    }

    @Test
    void anotherInstitutionNeverSeesTheRangesAndItsRangeIsAbsent() throws SQLException {
        Pay a = seedInvoicing(1);
        invoiceOf(a, 0);
        Pay b = seedInvoicing(1);
        UUID rangeOfA = invoiceRange(a);
        UUID rangeOfB = invoiceRange(b);
        String accountantOfA = tokenOf(a.accountant());
        String accountantOfB = tokenOf(b.accountant());

        JsonNode seenByB = HarnessProcess.json(get(REPORT, accountantOfB));

        assertThat(seenByB.get("total").asInt()).isOne();
        assertThat(seenByB.get("items").get(0).get("id").asString()).isEqualTo(rangeOfB.toString());
        assertThat(seenByB.get("items").get(0).get("issued").asLong()).isZero();
        assertProblem(get(REPORT + "/" + rangeOfA, accountantOfB), 404, "resource-not-found");
        assertProblem(get(REPORT + "/" + UUID.randomUUID(), accountantOfA), 404, "resource-not-found");
        assertThat(get(REPORT + "/" + rangeOfA, accountantOfA).statusCode()).isEqualTo(200);
    }

    @Test
    void theFiltersTheSortAndThePageAreAppliedByTheServerAndWhatItDoesNotAllowIsA400() throws SQLException {
        Pay pay = seedInvoicing(1);
        activeNoteRange(pay, EST, POINT, 1, 1000, today().plusDays(300));
        String accountant = tokenOf(pay.accountant());

        assertThat(HarnessProcess.json(get(REPORT + "?documentType=credit_note", accountant)).get("total").asInt()).isOne();
        assertThat(HarnessProcess.json(get(REPORT + "?documentType=invoice&status=active", accountant)).get("total").asInt()).isOne();
        assertThat(HarnessProcess.json(get(REPORT + "?status=suspended", accountant)).get("total").asInt()).isZero();
        JsonNode paged = HarnessProcess.json(get(REPORT + "?page=1&size=1&sort=rangeFrom,desc", accountant));
        assertThat(paged.get("total").asInt()).isEqualTo(2);
        assertThat(paged.get("items")).hasSize(1);
        assertThat(paged.get("size").asInt()).isOne();
        assertProblem(get(REPORT + "?size=201", accountant), 400, "validation-failed");
        assertProblem(get(REPORT + "?size=0", accountant), 400, "validation-failed");
        assertProblem(get(REPORT + "?page=-1", accountant), 400, "validation-failed");
        assertProblem(get(REPORT + "?sort=cai", accountant), 400, "validation-failed");
        assertProblem(get(REPORT + "?status=bogus", accountant), 400, "validation-failed");
        assertProblem(get(REPORT + "?documentType=bogus", accountant), 400, "validation-failed");
        assertProblem(get(REPORT + "/not-a-uuid", accountant), 400, "validation-failed");
        assertProblem(get(REPORT + "/" + invoiceRange(pay) + "?sort=issuedAt", accountant), 400, "validation-failed");
        assertProblem(get(REPORT + "/" + invoiceRange(pay) + "?size=201", accountant), 400, "validation-failed");
    }
}
