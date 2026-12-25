package com.confia.invoicing.web;

import static com.confia.shared.web.harness.ProblemAssertions.assertProblem;
import static org.assertj.core.api.Assertions.assertThat;

import com.confia.bootstrap.AdminProcessLauncher;
import com.confia.invoicing.InvoicingFixture;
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
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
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
 * The five routes of the void of an invoice on the real administrative process, started through the production launcher against a real
 * PostgreSQL with the least-privilege role of the application (docs/cortes/invoicing-invoice-voids.md). Every token is made by the
 * production issuer; the institution, its charges, its payments, its invoices and its ranges are seeded by {@link InvoicingFixture}.
 * Each case asserts the status, the problem code, the body and the rows. The CAI, the RTN and the names are fictional and every
 * fiscal value is PROVISIONAL (risk R02).
 */
class InvoiceVoidEndpointsIT extends InvoicingFixture {

    private static final String INVOICES = "/api/v1/invoicing/invoices";
    private static final String VOIDS = "/api/v1/invoicing/void-requests";
    private static final String RATE_LIMIT = "confia.web.rate-limit.";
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

    /** An institution whose cashier issued the invoice of a payment of 1,650.00 and that has a range of notes. */
    private record Invoiced(Pay pay, UUID payment, String invoiceId) {
    }

    private Invoiced invoiced() throws SQLException {
        Pay pay = seedInvoicing(1);
        activeNoteRange(pay, EST, POINT, 1, 1000, today().plusDays(300));
        return invoicedBy(pay);
    }

    private Invoiced invoicedBy(Pay pay) {
        return invoicedFor(pay, 0);
    }

    /** The invoice of a payment of 1,650.00 of the student at this position (each student has two months of charges to pay). */
    private Invoiced invoicedFor(Pay pay, int student) {
        UUID payment = cashPaymentOf(pay, student, "1650.00").id();
        String id = issueInvoice().issue(pay.cashier(), request(), "inv-" + UUID.randomUUID(), payment, EST, POINT).id()
                .toString();
        return new Invoiced(pay, payment, id);
    }

    private static String body(String reason, String text, String... amounts) {
        StringBuilder lines = new StringBuilder();
        for (int i = 0; i < amounts.length; i++) {
            lines.append(i == 0 ? "" : ",").append("{\"lineNumber\":").append(i + 1).append(",\"amount\":{\"amount\":\"")
                    .append(amounts[i]).append("\",\"currency\":\"HNL\"}}");
        }
        return "{\"lines\":[" + lines + "],\"reason\":\"" + reason + "\"" + (text == null ? "" : ",\"reasonText\":\"" + text + "\"")
                + "}";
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

    private static HttpResponse<String> send(String method, String path, String token, String idempotencyKey, String body) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .timeout(Duration.ofSeconds(30))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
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

    private static HttpResponse<String> ask(String invoice, String token, String key, String body) {
        return send("POST", INVOICES + "/" + invoice + "/void-requests", token, key, body);
    }

    private static HttpResponse<String> approve(String id, String token, String key) {
        return send("POST", VOIDS + "/" + id + "/approval", token, key, null);
    }

    private static HttpResponse<String> reject(String id, String token, String key) {
        return send("POST", VOIDS + "/" + id + "/rejection", token, key, null);
    }

    private static HttpResponse<String> get(String path, String token) {
        return send("GET", path, token, null, null);
    }

    private static String body(String reason, String text) {
        return "{\"reason\":\"" + reason + "\",\"reasonText\":\"" + text + "\"}";
    }

    private static final String TEXT = "El nombre del receptor se digito mal en la factura";

    private static String good() {
        return body("receiver_data_error", TEXT);
    }

    private long count(Invoiced i, String sql, Object... parameters) throws SQLException {
        return scalar(i.pay().institution(), sql, parameters);
    }

    private long requests(Invoiced i) throws SQLException {
        return count(i, "select count(*) from invoicing_invoice_void_request where institution_id = ?", i.pay().institution());
    }

    private long decisions(Invoiced i) throws SQLException {
        return count(i, "select count(*) from invoicing_invoice_void_decision where institution_id = ?", i.pay().institution());
    }

    private String statusOf(Invoiced i) throws SQLException {
        return text(i.pay(), "select status from invoicing_fiscal_document where institution_id = ? and id = ?",
                i.pay().institution(), UUID.fromString(i.invoiceId()));
    }

    // --- the acceptance criterion ---

    @Test
    void aCashierAsksAnAccountantApprovesAndTheInvoiceReadsVoidedWithItsRequestAndDecision() throws SQLException {
        Invoiced i = invoiced();
        String cashier = tokenOf(i.pay().cashier());
        String accountant = tokenOf(i.pay().accountant());
        String detailBefore = get(INVOICES + "/" + i.invoiceId(), accountant).body();
        assertThat(HarnessProcess.json(get(INVOICES + "/" + i.invoiceId(), accountant)).has("voidRequest"))
                .as("an invoice nobody asked to void carries no void request, as before").isFalse();
        assertThat(detailBefore).doesNotContain("voidRequest");

        HttpResponse<String> asked = ask(i.invoiceId(), cashier, "ask-1", good());

        assertThat(asked.statusCode()).as(asked.body()).isEqualTo(201);
        assertThat(asked.headers().allValues("Cache-Control")).containsExactly("no-store");
        JsonNode pending = HarnessProcess.json(asked);
        assertThat(pending.propertyNames()).containsExactly("id", "invoiceId", "invoiceNumber", "paymentId", "issuedBy", "reason",
                "reasonText", "requestedBy", "requestedAt", "expiresAt", "status");
        assertThat(pending.get("invoiceId").asString()).isEqualTo(i.invoiceId());
        assertThat(pending.get("invoiceNumber").asString()).isEqualTo("001-002-01-00000001");
        assertThat(pending.get("paymentId").asString()).isEqualTo(i.payment().toString());
        assertThat(pending.get("issuedBy").asString()).isEqualTo(i.pay().cashier().accountId().toString());
        assertThat(pending.get("requestedBy").asString()).isEqualTo(i.pay().cashier().accountId().toString());
        assertThat(pending.get("reason").asString()).isEqualTo("receiver_data_error");
        assertThat(pending.get("reasonText").asString()).isEqualTo(TEXT);
        assertThat(pending.get("status").asString()).isEqualTo("PENDING");
        assertThat(Duration.between(Instant.parse(pending.get("requestedAt").asString()),
                Instant.parse(pending.get("expiresAt").asString()))).isEqualTo(Duration.ofHours(72));
        String id = pending.get("id").asString();
        assertThat(statusOf(i)).as("asking changes nothing in the invoice").isEqualTo("issued");

        HttpResponse<String> approved = approve(id, accountant, "dec-1");

        assertThat(approved.statusCode()).as(approved.body()).isEqualTo(200);
        JsonNode done = HarnessProcess.json(approved);
        assertThat(done.propertyNames()).containsExactly("id", "invoiceId", "invoiceNumber", "paymentId", "issuedBy", "reason",
                "reasonText", "requestedBy", "requestedAt", "expiresAt", "status", "decision");
        assertThat(done.get("status").asString()).isEqualTo("APPROVED");
        assertThat(done.get("decision").propertyNames()).containsExactly("outcome", "decidedBy", "decidedAt");
        assertThat(done.get("decision").get("outcome").asString()).isEqualTo("APPROVED");
        assertThat(done.get("decision").get("decidedBy").asString()).isEqualTo(i.pay().accountant().accountId().toString());
        assertThat(statusOf(i)).isEqualTo("voided");

        JsonNode invoice = HarnessProcess.json(get(INVOICES + "/" + i.invoiceId(), accountant));
        assertThat(invoice.get("status").asString()).isEqualTo("voided");
        assertThat(invoice.get("voidRequest").get("id").asString()).isEqualTo(id);
        assertThat(invoice.get("voidRequest").get("status").asString()).isEqualTo("APPROVED");
        assertThat(invoice.get("voidRequest").get("decision").get("outcome").asString()).isEqualTo("APPROVED");

        JsonNode read = HarnessProcess.json(get(VOIDS + "/" + id, cashier));
        assertThat(read.get("status").asString()).as("the cashier of the payment reads it").isEqualTo("APPROVED");
        assertThat(count(i, "select count(*) from shared_audit_log where institution_id = ? and entity_id = ? and action in "
                + "('invoicing.invoice-void.requested', 'invoicing.invoice-void.approved') and reason = 'receiver_data_error'",
                i.pay().institution(), i.invoiceId())).isEqualTo(2);
        assertThat(count(i, "select count(*) from shared_audit_log where institution_id = ? and action = "
                + "'invoicing.invoice-void.approved' and approver_id = ?", i.pay().institution(),
                i.pay().accountant().accountId())).isOne();
        assertThat(count(i, "select count(*) from ledger_transaction where institution_id = ? and kind = 'CREDIT_NOTE'",
                i.pay().institution())).as("nothing was posted for the void").isZero();
    }

    @Test
    void aRejectionLeavesTheInvoiceIssuedAndAnotherRequestIsPossible() throws SQLException {
        Invoiced i = invoiced();
        String cashier = tokenOf(i.pay().cashier());
        String accountant = tokenOf(i.pay().accountant());
        String id = HarnessProcess.json(ask(i.invoiceId(), cashier, "ask-1", good())).get("id").asString();

        HttpResponse<String> rejected = reject(id, accountant, "dec-1");

        assertThat(rejected.statusCode()).as(rejected.body()).isEqualTo(200);
        assertThat(HarnessProcess.json(rejected).get("status").asString()).isEqualTo("REJECTED");
        assertThat(HarnessProcess.json(rejected).get("decision").get("outcome").asString()).isEqualTo("REJECTED");
        assertThat(statusOf(i)).isEqualTo("issued");
        assertThat(ask(i.invoiceId(), cashier, "ask-2", good()).statusCode()).isEqualTo(201);
    }

    // --- who may ask and who may decide ---

    @Test
    void theCashierAccountingAndTheSuperAdministratorAskAndOnlyAccountingAndTheSuperAdministratorDecide() throws SQLException {
        Pay pay = seedInvoicing(3);
        activeNoteRange(pay, EST, POINT, 1, 1000, today().plusDays(300));
        Invoiced i = invoicedFor(pay, 0);
        String superAdmin = token(i.pay().institution(), "super_admin");
        String accounting = tokenOf(i.pay().accountant());
        String cashier = tokenOf(i.pay().cashier());
        String administrator = tokenOf(i.pay().administrator());
        String auditor = token(i.pay().institution(), "auditor");
        String coordinator = token(i.pay().institution(), "academic_coordinator");
        Invoiced second = invoicedFor(pay, 1);
        Invoiced third = invoicedFor(pay, 2);

        assertProblem(ask(i.invoiceId(), administrator, "k-1", good()), 403, "forbidden");
        assertProblem(ask(i.invoiceId(), auditor, "k-2", good()), 403, "forbidden");
        assertProblem(ask(i.invoiceId(), coordinator, "k-3", good()), 403, "forbidden");
        assertThat(requests(i)).as("refused before the use case").isZero();
        assertThat(ask(i.invoiceId(), cashier, "k-4", good()).statusCode()).as("request-void").isEqualTo(201);
        assertThat(ask(second.invoiceId(), accounting, "k-5", good()).statusCode()).as("void, accounting").isEqualTo(201);
        assertThat(ask(third.invoiceId(), superAdmin, "k-6", good()).statusCode()).as("void, super administrator").isEqualTo(201);

        String id = HarnessProcess.json(get(VOIDS + "?invoiceId=" + i.invoiceId(), accounting)).get("items").get(0).get("id")
                .asString();
        assertProblem(approve(id, cashier, "d-1"), 403, "forbidden");
        assertProblem(reject(id, cashier, "d-2"), 403, "forbidden");
        assertProblem(approve(id, administrator, "d-3"), 403, "forbidden");
        assertProblem(approve(id, auditor, "d-4"), 403, "forbidden");
        assertProblem(approve(id, null, "d-5"), 401, "authentication-required");
        assertProblem(ask(i.invoiceId(), null, "k-7", good()), 401, "authentication-required");
        assertProblem(get(VOIDS + "/" + id, null), 401, "authentication-required");
        assertProblem(get(VOIDS + "/" + id, coordinator), 403, "forbidden");
        assertThat(decisions(i)).isZero();
        assertThat(approve(id, superAdmin, "d-6").statusCode()).as("the super administrator decides").isEqualTo(200);
        assertThat(statusOf(i)).isEqualTo("voided");
    }

    @Test
    void theIssuerAndTheRequesterNeverDecideAndTheAnswerIs403WithItsOwnCode() throws SQLException {
        Invoiced i = invoiced();
        // The accountant issued the invoice of this payment: accounting holds the permission to void and still may not decide.
        UUID payment = cashPaymentOf(i.pay(), 0, "1650.00").id();
        String issuedByAccounting = issueInvoice().issue(i.pay().accountant(), request(), "inv-acc", payment, EST, POINT).id()
                .toString();
        Invoiced byAccounting = new Invoiced(i.pay(), payment, issuedByAccounting);
        String accountant = tokenOf(i.pay().accountant());
        String superAdmin = token(i.pay().institution(), "super_admin");
        String id = HarnessProcess.json(ask(issuedByAccounting, superAdmin, "ask-1", good())).get("id").asString();

        assertProblem(approve(id, accountant, "d-1"), 403, "invoice-void-issuer-cannot-decide");
        assertProblem(reject(id, accountant, "d-2"), 403, "invoice-void-issuer-cannot-decide");
        assertProblem(approve(id, superAdmin, "d-3"), 403, "invoice-void-requester-cannot-decide");
        assertProblem(reject(id, superAdmin, "d-4"), 403, "invoice-void-requester-cannot-decide");

        assertThat(decisions(byAccounting)).isZero();
        assertThat(statusOf(byAccounting)).isEqualTo("issued");
    }

    // --- idempotency ---

    @Test
    void theSameKeyAnswersTheSameRequestAndTheSameDecisionAndAnotherBodyIsRefused() throws SQLException {
        Invoiced i = invoiced();
        String cashier = tokenOf(i.pay().cashier());
        String accountant = tokenOf(i.pay().accountant());
        String id = HarnessProcess.json(ask(i.invoiceId(), cashier, "ask-1", good())).get("id").asString();

        HttpResponse<String> replay = ask(i.invoiceId(), cashier, "ask-1", good());
        assertThat(replay.statusCode()).isEqualTo(201);
        assertThat(HarnessProcess.json(replay).get("id").asString()).isEqualTo(id);
        assertProblem(ask(i.invoiceId(), cashier, "ask-1", body("other", TEXT)), 422, "idempotency-payload-mismatch");

        assertThat(approve(id, accountant, "dec-1").statusCode()).isEqualTo(200);
        HttpResponse<String> again = approve(id, accountant, "dec-1");
        assertThat(again.statusCode()).isEqualTo(200);
        assertThat(HarnessProcess.json(again).get("status").asString()).isEqualTo("APPROVED");
        assertProblem(reject(id, accountant, "dec-1"), 422, "idempotency-payload-mismatch");

        assertThat(requests(i)).isOne();
        assertThat(decisions(i)).isOne();
        assertThat(count(i, "select count(*) from shared_audit_log where institution_id = ? and action like 'invoicing.invoice-void.%'",
                i.pay().institution())).as("the replays wrote no audit entry").isEqualTo(2);
    }

    // --- 400 ---

    @Test
    void aMissingKeyAndAMalformedBodyAreRefusedBeforeAnythingIsWritten() throws SQLException {
        Invoiced i = invoiced();
        String cashier = tokenOf(i.pay().cashier());
        String accountant = tokenOf(i.pay().accountant());
        String id = HarnessProcess.json(ask(i.invoiceId(), cashier, "ask-1", good())).get("id").asString();
        String other = invoicedBy(i.pay()).invoiceId();

        assertProblem(ask(other, cashier, null, good()), 400, "idempotency-key-missing");
        assertProblem(ask(other, cashier, "has space", good()), 400, "validation-failed");
        assertProblem(ask(other, cashier, "k-1", "{\"reason\":\"other\"}"), 400, "validation-failed");
        assertProblem(ask(other, cashier, "k-2", "{\"reasonText\":\"" + TEXT + "\"}"), 400, "validation-failed");
        assertProblem(ask(other, cashier, "k-3", body("not_a_reason", TEXT)), 400, "validation-failed");
        assertProblem(ask(other, cashier, "k-4", body("other", "corto")), 400, "validation-failed");
        assertProblem(ask(other, cashier, "k-5", body("other", "x".repeat(501))), 400, "validation-failed");
        assertProblem(ask(other, cashier, "k-6", body("other", TEXT + "\\n" + TEXT)), 400, "validation-failed");
        assertProblem(ask(other, cashier, "k-7", "{\"reason\":\"other\",\"reasonText\":12345678901234567890123}"), 400,
                "validation-failed");
        assertProblem(ask("not-a-uuid", cashier, "k-8", good()), 400, "validation-failed");
        assertProblem(approve(id, accountant, null), 400, "idempotency-key-missing");
        assertProblem(reject(id, accountant, null), 400, "idempotency-key-missing");
        assertProblem(approve("not-a-uuid", accountant, "k-9"), 400, "validation-failed");
        assertProblem(get(VOIDS + "/not-a-uuid", accountant), 400, "validation-failed");
        assertProblem(get(VOIDS + "?size=201", accountant), 400, "validation-failed");
        assertProblem(get(VOIDS + "?status=BOGUS", accountant), 400, "validation-failed");
        // The values are uppercase and exact: no case folding, no padding, no trailing line break.
        for (String value : new String[] {"pending", "Approved", "%20PENDING", "PENDING%20", "PENDING%0A", "PENDING%7CAPPROVED", ""}) {
            assertProblem(get(VOIDS + "?status=" + value, accountant), 400, "validation-failed");
        }
        assertProblem(get(VOIDS + "?sort=reasonText", accountant), 400, "validation-failed");

        assertThat(requests(i)).as("only the first request").isOne();
        assertThat(decisions(i)).isZero();
    }

    @Test
    void aTextThatIsTooShortOnceStrippedIsRefusedWithItsOwnCode() throws SQLException {
        Invoiced i = invoiced();
        String cashier = tokenOf(i.pay().cashier());

        assertProblem(ask(i.invoiceId(), cashier, "k-1", body("other", "   " + "a".repeat(10) + "   " + "b".repeat(5))), 422,
                "invoice-void-reason-invalid");
        assertThat(requests(i)).isZero();
    }

    // --- 404 ---

    @Test
    void anInvoiceOrARequestOfAnotherInstitutionOrOutOfTheReachOfTheCashierIsAbsent() throws SQLException {
        Invoiced a = invoiced();
        Invoiced b = invoiced();
        String cashierOfA = tokenOf(a.pay().cashier());
        String accountantOfA = tokenOf(a.pay().accountant());
        String accountantOfB = tokenOf(b.pay().accountant());
        String id = HarnessProcess.json(ask(a.invoiceId(), cashierOfA, "ask-1", good())).get("id").asString();

        assertProblem(ask(a.invoiceId(), accountantOfB, "x-1", good()), 404, "resource-not-found");
        assertProblem(ask(UUID.randomUUID().toString(), accountantOfB, "x-2", good()), 404, "resource-not-found");
        assertProblem(approve(id, accountantOfB, "x-3"), 404, "resource-not-found");
        assertProblem(reject(id, accountantOfB, "x-4"), 404, "resource-not-found");
        assertProblem(get(VOIDS + "/" + id, accountantOfB), 404, "resource-not-found");
        assertProblem(approve(UUID.randomUUID().toString(), accountantOfA, "x-5"), 404, "resource-not-found");
        assertThat(HarnessProcess.json(get(VOIDS, accountantOfB)).get("items")).isEmpty();
        assertThat(HarnessProcess.json(get(VOIDS, accountantOfB)).get("total").asInt()).isZero();
        // The other cashier of the same institution did not register the payment: the invoice and its request are absent for it.
        String otherCashier = tokenOf(a.pay().otherCashier());
        assertProblem(ask(a.invoiceId(), otherCashier, "x-6", good()), 404, "resource-not-found");
        assertProblem(get(VOIDS + "/" + id, otherCashier), 404, "resource-not-found");
        assertThat(HarnessProcess.json(get(VOIDS, otherCashier)).get("items")).isEmpty();
        assertThat(requests(a)).isOne();
        assertThat(requests(b)).isZero();
        assertThat(decisions(a)).isZero();
    }

    // --- 409 ---

    @Test
    void everyRefusalOfTheRulesAnswersItsOwnCodeAndLeavesTheInvoiceAsItWas() throws SQLException {
        Invoiced i = invoiced();
        String cashier = tokenOf(i.pay().cashier());
        String accountant = tokenOf(i.pay().accountant());
        String superAdmin = token(i.pay().institution(), "super_admin");
        String id = HarnessProcess.json(ask(i.invoiceId(), cashier, "ask-1", good())).get("id").asString();

        assertProblem(ask(i.invoiceId(), cashier, "ask-2", good()), 409, "invoice-void-request-pending");
        assertThat(approve(id, accountant, "dec-1").statusCode()).isEqualTo(200);
        assertProblem(approve(id, superAdmin, "dec-2"), 409, "invoice-void-request-already-decided");
        assertProblem(reject(id, superAdmin, "dec-3"), 409, "invoice-void-request-already-decided");
        assertProblem(ask(i.invoiceId(), cashier, "ask-3", good()), 409, "fiscal-document-already-voided");

        Invoiced credited = invoicedBy(i.pay());
        assertThat(send("POST", INVOICES + "/" + credited.invoiceId() + "/credit-notes", accountant, "note-1",
                "{\"lines\":[{\"lineNumber\":1,\"amount\":{\"amount\":\"100.00\",\"currency\":\"HNL\"}}],\"reason\":\"amount_error\"}")
                .statusCode()).isEqualTo(201);
        assertProblem(ask(credited.invoiceId(), cashier, "ask-4", good()), 409, "invoice-has-credit-notes");
        assertProblem(send("POST", INVOICES + "/" + i.invoiceId() + "/credit-notes", accountant, "note-2",
                "{\"lines\":[{\"lineNumber\":1,\"amount\":{\"amount\":\"100.00\",\"currency\":\"HNL\"}}],\"reason\":\"amount_error\"}"),
                409, "credit-note-invoice-voided");

        assertThat(requests(i)).as("only the first request: the refused ones wrote nothing").isOne();
        assertThat(decisions(i)).isOne();
        assertThat(statusOf(i)).isEqualTo("voided");
        assertThat(statusOf(credited)).isEqualTo("credited");
    }

    /**
     * Ages a row the way no use case can: as the superuser of the container with the triggers off, because the records of a void are
     * insert-only and the use cases take the time from the clock of the database. Exactly one row moves.
     */
    private static void backDate(String sql, Object... parameters) throws SQLException {
        try (Connection c = SharedPostgresContainer.connectionAs("postgres"); Statement s = c.createStatement()) {
            s.execute("set session_replication_role = replica");
            try (PreparedStatement update = c.prepareStatement(sql)) {
                for (int n = 0; n < parameters.length; n++) {
                    update.setObject(n + 1, parameters[n]);
                }
                assertThat(update.executeUpdate()).as(sql).isOne();
            }
        }
    }

    @Test
    void anApprovalOfARequestOlderThanSeventyTwoHoursAnswers409ExpiredAndLeavesTheInvoiceIssuedWithNoDecision() throws SQLException {
        Invoiced i = invoiced();
        String cashier = tokenOf(i.pay().cashier());
        String accountant = tokenOf(i.pay().accountant());
        String id = HarnessProcess.json(ask(i.invoiceId(), cashier, "ask-1", good())).get("id").asString();
        backDate("update invoicing_invoice_void_request set requested_at = requested_at - interval '73 hours' "
                + "where institution_id = ? and id = ?", i.pay().institution(), UUID.fromString(id));

        assertProblem(approve(id, accountant, "dec-1"), 409, "invoice-void-request-expired");

        assertThat(statusOf(i)).as("the invoice is still issued").isEqualTo("issued");
        assertThat(decisions(i)).as("no decision row").isZero();
        assertThat(requests(i)).isOne();
        assertThat(HarnessProcess.json(get(VOIDS + "/" + id, accountant)).get("status").asString()).isEqualTo("EXPIRED");
    }

    @Test
    void anApprovalAfterTheHondurasDayOfTheInvoiceClosedAnswers409WindowClosedAndLeavesTheInvoiceIssuedWithNoDecision()
            throws SQLException {
        Invoiced i = invoiced();
        String cashier = tokenOf(i.pay().cashier());
        String accountant = tokenOf(i.pay().accountant());
        String id = HarnessProcess.json(ask(i.invoiceId(), cashier, "ask-1", good())).get("id").asString();
        // The invoice was issued two days ago, so the day of Honduras it was issued on is closed; the request is still within 72 hours.
        backDate("update invoicing_fiscal_document set issued_at = issued_at - interval '2 days' where institution_id = ? and id = ?",
                i.pay().institution(), UUID.fromString(i.invoiceId()));

        assertProblem(approve(id, accountant, "dec-1"), 409, "invoice-void-window-closed");

        assertThat(statusOf(i)).as("the invoice is still issued").isEqualTo("issued");
        assertThat(decisions(i)).as("no decision row").isZero();
        assertThat(requests(i)).isOne();
    }

    // --- the reads ---

    @Test
    void theListIsPaginatedFilteredByStatusAndByInvoiceAndOrderedNewestFirst() throws SQLException {
        Pay pay = seedInvoicing(3);
        activeNoteRange(pay, EST, POINT, 1, 1000, today().plusDays(300));
        Invoiced first = invoicedFor(pay, 0);
        Invoiced second = invoicedFor(pay, 1);
        Invoiced third = invoicedFor(pay, 2);
        String cashier = tokenOf(first.pay().cashier());
        String accountant = tokenOf(first.pay().accountant());
        String firstId = HarnessProcess.json(ask(first.invoiceId(), cashier, "a-1", good())).get("id").asString();
        String secondId = HarnessProcess.json(ask(second.invoiceId(), cashier, "a-2", good())).get("id").asString();
        String thirdId = HarnessProcess.json(ask(third.invoiceId(), cashier, "a-3", good())).get("id").asString();
        approve(firstId, accountant, "d-1");
        reject(secondId, accountant, "d-2");

        JsonNode all = HarnessProcess.json(get(VOIDS, accountant));
        assertThat(all.propertyNames()).containsExactly("items", "total", "page", "size");
        assertThat(all.get("total").asInt()).isEqualTo(3);
        assertThat(all.get("size").asInt()).isEqualTo(50);
        assertThat(all.get("items")).extracting(item -> item.get("id").asString()).containsExactly(thirdId, secondId, firstId);
        assertThat(HarnessProcess.json(get(VOIDS + "?sort=requestedAt,asc", accountant)).get("items"))
                .extracting(item -> item.get("id").asString()).containsExactly(firstId, secondId, thirdId);
        for (String[] filter : new String[][] {{"PENDING", thirdId}, {"APPROVED", firstId}, {"REJECTED", secondId}}) {
            assertThat(HarnessProcess.json(get(VOIDS + "?status=" + filter[0], accountant)).get("items"))
                    .as(filter[0]).extracting(item -> item.get("id").asString()).containsExactly(filter[1]);
        }
        assertThat(HarnessProcess.json(get(VOIDS + "?status=EXPIRED", accountant)).get("total").asInt()).isZero();
        assertThat(HarnessProcess.json(get(VOIDS + "?invoiceId=" + second.invoiceId(), accountant)).get("items"))
                .extracting(item -> item.get("id").asString()).containsExactly(secondId);
        JsonNode page = HarnessProcess.json(get(VOIDS + "?page=1&size=2", accountant));
        assertThat(page.get("items")).hasSize(1);
        assertThat(page.get("total").asInt()).isEqualTo(3);
        assertThat(page.get("page").asInt()).isOne();
        assertThat(page.get("size").asInt()).isEqualTo(2);
    }
}
