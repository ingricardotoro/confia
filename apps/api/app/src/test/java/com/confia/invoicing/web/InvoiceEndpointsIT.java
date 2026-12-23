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
 * The three routes of the invoices on the real administrative process, started through the production launcher against a real
 * PostgreSQL with the least-privilege role of the application (docs/cortes/invoicing-invoice-issuance.md). Every token is made by the
 * production issuer; the institution, its charges, its payments (registered through the real use cases) and its accounts are seeded by
 * {@link InvoicingFixture}. Each case asserts the status, the problem code, the body and the rows. The CAI, the RTN and the names are
 * fictional.
 */
class InvoiceEndpointsIT extends InvoicingFixture {

    private static final String INVOICES = "/api/v1/invoicing/invoices";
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

    private static String body(UUID payment, String establishment, String point) {
        return "{\"paymentId\":\"" + payment + "\",\"establishmentCode\":\"" + establishment
                + "\",\"emissionPointCode\":\"" + point + "\"}";
    }

    private String token(UUID institution, String roleCode) throws SQLException {
        UUID account = UUID.randomUUID();
        StaffRoleFixtures.committed(institution, account, roleCode);
        return tokenOf(institution, account);
    }

    private String tokenOf(AuthenticatedActor actor) {
        return tokenOf(actor.institutionId(), actor.accountId());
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

    private static HttpResponse<String> post(String token, String key, String body) {
        return send("POST", INVOICES, token, key, body);
    }

    private static HttpResponse<String> get(String path, String token) {
        return send("GET", path, token, null, null);
    }

    // --- the acceptance criterion ---

    @Test
    void anAccountantIssuesTheInvoiceOfAConfirmedPaymentAndReadsItBackByIdAndByPayment() throws SQLException {
        Pay pay = seedInvoicing(1);
        UUID payment = cashPaymentOf(pay, 0, "1650.00").id();
        String accountant = tokenOf(pay.accountant());

        HttpResponse<String> issued = post(accountant, "inv-1", body(payment, EST, POINT));

        assertThat(issued.statusCode()).as(issued.body()).isEqualTo(201);
        assertThat(issued.headers().allValues("Cache-Control")).containsExactly("no-store");
        JsonNode invoice = HarnessProcess.json(issued);
        assertThat(invoice.propertyNames()).containsExactly("id", "documentType", "status", "caiRangeId", "number",
                "establishmentCode", "emissionPointCode", "typeCode", "sequenceNumber", "cai", "authorizedFrom",
                "authorizedTo", "issuanceDeadline", "issuedAt", "issuer", "receiverName", "receiverHasRtn", "subtotal",
                "discountTotal", "taxTotal", "grandTotal", "paymentId", "contentHash", "issuedBy", "lines", "creditNotes");
        assertThat(invoice.get("number").asString()).isEqualTo("001-002-01-00000001");
        assertThat(invoice.get("status").asString()).isEqualTo("issued");
        assertThat(invoice.get("documentType").asString()).isEqualTo("invoice");
        assertThat(invoice.get("paymentId").asString()).isEqualTo(payment.toString());
        assertThat(invoice.get("issuedBy").asString()).isEqualTo(pay.accountant().accountId().toString());
        assertThat(invoice.get("receiverName").asString()).isEqualTo("Maria Perez");
        assertThat(invoice.get("receiverHasRtn").asBoolean()).isTrue();
        assertThat(invoice.get("issuer").get("name").asString()).isEqualTo("Colegio de prueba");
        assertThat(invoice.get("grandTotal").propertyNames()).containsExactly("amount", "currency");
        assertThat(invoice.get("grandTotal").get("amount").asString()).isEqualTo("1650.00");
        assertThat(invoice.get("grandTotal").get("currency").asString()).isEqualTo("HNL");
        assertThat(invoice.get("taxTotal").get("amount").asString()).isEqualTo("150.00");
        assertThat(invoice.get("contentHash").asString()).matches("[0-9a-f]{64}");
        JsonNode line = invoice.get("lines").get(0);
        assertThat(line.propertyNames()).containsExactly("lineNumber", "chargeId", "description", "quantity", "unitPrice",
                "discountAmount", "taxRatePercent", "taxAmount", "lineTotal", "uncreditedTotal");
        assertThat(line.get("unitPrice").get("amount").asString()).isEqualTo("1500.00");
        assertThat(line.get("taxRatePercent").asString()).isEqualTo("10.0000");
        assertThat(issued.body()).as("the RTN of the receiver is never returned").doesNotContain(RTN);
        String id = invoice.get("id").asString();

        HttpResponse<String> read = get(INVOICES + "/" + id, accountant);
        assertThat(read.statusCode()).isEqualTo(200);
        assertThat(HarnessProcess.json(read).get("contentHash").asString()).isEqualTo(invoice.get("contentHash").asString());
        assertThat(read.body()).doesNotContain(RTN);
        HttpResponse<String> list = get(INVOICES + "?paymentId=" + payment, accountant);
        assertThat(list.statusCode()).isEqualTo(200);
        JsonNode page = HarnessProcess.json(list);
        assertThat(page.propertyNames()).containsExactly("items", "total", "page", "size");
        assertThat(page.get("total").asLong()).isEqualTo(1);
        assertThat(page.get("items").get(0).get("id").asString()).isEqualTo(id);
        assertThat(page.get("items").get(0).propertyNames()).containsExactly("id", "number", "status", "issuedAt",
                "receiverName", "grandTotal", "paymentId");
        assertThat(scalar(pay.institution(), "select count(*) from shared_audit_log where institution_id = ? and action = "
                + "'invoicing.invoice.issued' and entity_id = ?", pay.institution(), id)).isEqualTo(1);
    }

    @Test
    void theListPagesOnTheServerNewestFirstAndBoundsTheSize() throws SQLException {
        Pay pay = seedInvoicing(1);
        String cashier = tokenOf(pay.cashier());
        for (int i = 0; i < 3; i++) {
            UUID payment = cashPaymentOf(pay, 0, "100.00").id();
            assertThat(post(cashier, "p-" + i, body(payment, EST, POINT)).statusCode()).isEqualTo(201);
        }

        JsonNode first = HarnessProcess.json(get(INVOICES + "?page=0&size=2", tokenOf(pay.accountant())));
        JsonNode second = HarnessProcess.json(get(INVOICES + "?page=1&size=2", tokenOf(pay.accountant())));

        assertThat(first.get("total").asLong()).isEqualTo(3);
        assertThat(first.get("items")).hasSize(2);
        assertThat(second.get("items")).hasSize(1);
        assertThat(first.get("items").get(0).get("number").asString()).isEqualTo("001-002-01-00000003");
        assertThat(second.get("items").get(0).get("number").asString()).isEqualTo("001-002-01-00000001");
        assertProblem(get(INVOICES + "?size=201", tokenOf(pay.accountant())), 400, "validation-failed");
        assertProblem(get(INVOICES + "?sort=receiverName", tokenOf(pay.accountant())), 400, "validation-failed");
    }

    // --- idempotency ---

    @Test
    void theSameKeyAnswersTheSameInvoiceAgainAndAnotherKeyOrAnotherBodyIsRefused() throws SQLException {
        Pay pay = seedInvoicing(1);
        UUID payment = cashPaymentOf(pay, 0, "1650.00").id();
        String accountant = tokenOf(pay.accountant());
        String id = HarnessProcess.json(post(accountant, "inv-1", body(payment, EST, POINT))).get("id").asString();

        HttpResponse<String> replay = post(accountant, "inv-1", body(payment, EST, POINT));
        assertThat(replay.statusCode()).isEqualTo(201);
        assertThat(HarnessProcess.json(replay).get("id").asString()).isEqualTo(id);
        assertProblem(post(accountant, "inv-2", body(payment, EST, POINT)), 409, "payment-already-invoiced");
        assertProblem(post(accountant, "inv-1", body(payment, EST, "009")), 422, "idempotency-payload-mismatch");

        assertThat(scalar(pay.institution(), "select count(*) from invoicing_fiscal_document where institution_id = ?",
                pay.institution())).isEqualTo(1);
        assertThat(scalar(pay.institution(), "select current_number from invoicing_cai_range where institution_id = ?",
                pay.institution())).isEqualTo(1);
    }

    // --- 400 ---

    @Test
    void aMissingKeyAndAMalformedBodyAreRefusedBeforeAnythingIsWritten() throws SQLException {
        Pay pay = seedInvoicing(1);
        UUID payment = cashPaymentOf(pay, 0, "1650.00").id();
        String accountant = tokenOf(pay.accountant());

        assertProblem(post(accountant, null, body(payment, EST, POINT)), 400, "idempotency-key-missing");
        assertProblem(post(accountant, "has space", body(payment, EST, POINT)), 400, "validation-failed");
        assertProblem(post(accountant, "k-1", "{\"establishmentCode\":\"001\",\"emissionPointCode\":\"002\"}"), 400,
                "validation-failed");
        assertProblem(post(accountant, "k-2", body(payment, "no es codigo!", POINT)), 400, "validation-failed");
        assertProblem(post(accountant, "k-3", "{\"paymentId\":\"" + payment + "\",\"establishmentCode\":1,"
                + "\"emissionPointCode\":\"002\"}"), 400, "validation-failed");
        assertProblem(post(accountant, "k-4", "{\"paymentId\":\"not-a-uuid\",\"establishmentCode\":\"001\","
                + "\"emissionPointCode\":\"002\"}"), 400, "validation-failed");
        assertProblem(get(INVOICES + "/not-a-uuid", accountant), 400, "validation-failed");

        assertThat(scalar(pay.institution(), "select count(*) from invoicing_fiscal_document where institution_id = ?",
                pay.institution())).isZero();
    }

    // --- 401 / 403 / 404 ---

    @Test
    void withoutAPermissionOrWithoutACredentialTheRoutesAnswerUniformly() throws SQLException {
        Pay pay = seedInvoicing(1);
        UUID payment = cashPaymentOf(pay, 0, "1650.00").id();
        String accountant = tokenOf(pay.accountant());
        String id = HarnessProcess.json(post(accountant, "inv-1", body(payment, EST, POINT))).get("id").asString();
        String administrator = tokenOf(pay.administrator());
        String coordinator = token(pay.institution(), "academic_coordinator");
        String auditor = token(pay.institution(), "auditor");

        assertProblem(post(administrator, "k-1", body(payment, EST, POINT)), 403, "forbidden");
        assertProblem(post(auditor, "k-2", body(payment, EST, POINT)), 403, "forbidden");
        assertProblem(post(coordinator, "k-3", body(payment, EST, POINT)), 403, "forbidden");
        assertProblem(get(INVOICES, coordinator), 403, "forbidden");
        assertProblem(get(INVOICES + "/" + id, coordinator), 403, "forbidden");
        assertThat(get(INVOICES + "/" + id, administrator).statusCode()).isEqualTo(200);
        assertThat(get(INVOICES + "/" + id, auditor).statusCode()).isEqualTo(200);
        assertProblem(post(null, "k-4", body(payment, EST, POINT)), 401, "authentication-required");
        assertProblem(get(INVOICES, null), 401, "authentication-required");
        assertThat(scalar(pay.institution(), "select count(*) from invoicing_fiscal_document where institution_id = ?",
                pay.institution())).isEqualTo(1);
    }

    @Test
    void aPaymentOrAnInvoiceOfAnotherInstitutionIsAsAbsentAsOneThatDoesNotExist() throws SQLException {
        Pay a = seedInvoicing(1);
        Pay b = seedInvoicing(1);
        UUID paymentOfA = cashPaymentOf(a, 0, "1650.00").id();
        String accountantOfA = tokenOf(a.accountant());
        String id = HarnessProcess.json(post(accountantOfA, "inv-1", body(paymentOfA, EST, POINT))).get("id").asString();
        String accountantOfB = tokenOf(b.accountant());

        assertProblem(post(accountantOfB, "x-1", body(paymentOfA, EST, POINT)), 404, "resource-not-found");
        assertProblem(post(accountantOfB, "x-2", body(UUID.randomUUID(), EST, POINT)), 404, "resource-not-found");
        assertProblem(get(INVOICES + "/" + id, accountantOfB), 404, "resource-not-found");
        assertThat(HarnessProcess.json(get(INVOICES, accountantOfB)).get("total").asLong()).isZero();
        assertThat(HarnessProcess.json(get(INVOICES + "?paymentId=" + paymentOfA, accountantOfB)).get("items")).isEmpty();
        assertProblem(get(INVOICES + "/" + UUID.randomUUID(), accountantOfA), 404, "resource-not-found");
    }

    @Test
    void aCashierDoesNotInvoiceAPaymentOfAnotherCashier() throws SQLException {
        Pay pay = seedInvoicing(1);
        UUID payment = cashPaymentOf(pay, 0, "1650.00").id();

        assertProblem(post(tokenOf(pay.otherCashier()), "k-1", body(payment, EST, POINT)), 404, "resource-not-found");
        assertThat(post(tokenOf(pay.cashier()), "k-2", body(payment, EST, POINT)).statusCode()).isEqualTo(201);
    }

    @Test
    void aCashierSeesOnlyTheInvoicesOfItsOwnPaymentsAndAccountingSeesAll() throws SQLException {
        Pay pay = seedInvoicing(2);
        openSession(pay.otherCashier(), "500.00");
        UUID own = cashPaymentOf(pay, 0, "1650.00").id();
        UUID foreign = registerPayment().register(pay.otherCashier(), request(), "pay-" + UUID.randomUUID(),
                cash(pay.student(1), "1650.00")).id();
        String accountant = tokenOf(pay.accountant());
        String ownId = HarnessProcess.json(post(accountant, "o-1", body(own, EST, POINT))).get("id").asString();
        String foreignId = HarnessProcess.json(post(accountant, "o-2", body(foreign, EST, POINT))).get("id").asString();
        String cashier = tokenOf(pay.cashier());

        assertThat(get(INVOICES + "/" + ownId, cashier).statusCode()).isEqualTo(200);
        assertProblem(get(INVOICES + "/" + foreignId, cashier), 404, "resource-not-found");
        JsonNode page = HarnessProcess.json(get(INVOICES, cashier));
        assertThat(page.get("total").asLong()).isEqualTo(1);
        assertThat(page.get("items")).hasSize(1);
        assertThat(page.get("items").get(0).get("id").asString()).isEqualTo(ownId);
        assertThat(HarnessProcess.json(get(INVOICES + "?paymentId=" + foreign, cashier)).get("total").asLong()).isZero();
        assertThat(get(INVOICES + "/" + foreignId, accountant).statusCode()).isEqualTo(200);
        assertThat(HarnessProcess.json(get(INVOICES, accountant)).get("total").asLong()).isEqualTo(2);
    }

    // --- 409 / 422: every rejection has its own problem ---

    @Test
    void everyRefusalOfTheRangeAndOfThePaymentHasItsOwnProblemCode() throws SQLException {
        Pay pay = seedInvoicing(1);
        UUID confirmed = cashPaymentOf(pay, 0, "1650.00").id();
        UUID declared = registerPayment().register(pay.cashier(), request(), "declare-1",
                transfer(pay.student(0), "1650.00", "REF-1")).id();
        String accountant = tokenOf(pay.accountant());

        assertProblem(post(accountant, "k-1", body(declared, EST, POINT)), 409, "payment-not-invoiceable");
        assertProblem(post(accountant, "k-2", body(confirmed, EST, "009")), 409, "no-active-cai-range");
        ownerExec(pay, "update invoicing_cai_range set status = 'suspended', suspended_by = ?, suspended_at = "
                + "clock_timestamp(), suspension_reason = 'Prueba' where institution_id = ?", pay.accountant().accountId(),
                pay.institution());
        assertProblem(post(accountant, "k-3", body(confirmed, EST, POINT)), 409, "no-active-cai-range");
        assertThat(scalar(pay.institution(), "select current_number from invoicing_cai_range where institution_id = ?",
                pay.institution())).isZero();
    }

    @Test
    void anExhaustedRangeAndAPassedDeadlineAreRefusedWithTheirOwnCode() throws SQLException {
        Pay pay = seedPayments(2);
        accrueFebruary(pay.env(), "feb");
        UUID guardian = guardian(pay, "Maria", "Perez", RTN);
        link(pay, guardian, pay.student(0));
        link(pay, guardian, pay.student(1));
        activeRange(pay, EST, POINT, 3, 3, todayInHonduras().plusDays(30));
        activeRange(pay, EST, "007", 1, 1000, todayInHonduras().minusDays(1));
        UUID first = cashPaymentOf(pay, 0, "1650.00").id();
        UUID second = cashPaymentOf(pay, 1, "1650.00").id();
        String accountant = tokenOf(pay.accountant());

        assertThat(post(accountant, "k-1", body(first, EST, POINT)).statusCode()).isEqualTo(201);
        assertProblem(post(accountant, "k-2", body(second, EST, POINT)), 409, "cai-range-exhausted");
        assertProblem(post(accountant, "k-3", body(second, EST, "007")), 409, "cai-range-deadline-passed");
    }

    @Test
    void aPaymentWithoutAnyoneToInvoiceIsRefusedAsUnprocessable() throws SQLException {
        Pay pay = seedPayments(1);
        accrueFebruary(pay.env(), "feb");
        activeRange(pay, EST, POINT, 1, 1000, todayInHonduras().plusDays(300));
        UUID payment = cashPaymentOf(pay, 0, "1650.00").id();

        assertProblem(post(tokenOf(pay.accountant()), "k-1", body(payment, EST, POINT)), 422, "invoice-receiver-missing");
        assertThat(scalar(pay.institution(), "select current_number from invoicing_cai_range where institution_id = ?",
                pay.institution())).isZero();
    }

    // --- S3: an invoiced payment is not reversed ---

    @Test
    void theReversalOfAnInvoicedPaymentIsRefusedWithAMessageThatExplainsIt() throws SQLException {
        Pay pay = seedInvoicing(1);
        UUID payment = cashPaymentOf(pay, 0, "1650.00").id();
        assertThat(post(tokenOf(pay.accountant()), "inv-1", body(payment, EST, POINT)).statusCode()).isEqualTo(201);

        HttpResponse<String> refused = send("POST", "/api/v1/payments/" + payment + "/reversal-requests",
                tokenOf(pay.administrator()), "rev-1", "{\"reason\":\"Cobro duplicado del mismo recibo de caja\"}");

        JsonNode problem = assertProblem(refused, 409, "payment-invoiced");
        assertThat(problem.get("detail").asString()).contains("anulacion").contains("nota de credito");
        assertThat(scalar(pay.institution(), "select count(*) from payments_payment_reversal_request where institution_id = ?",
                pay.institution())).isZero();
    }
}
