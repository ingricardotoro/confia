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
 * The two routes of the credit notes on the real administrative process, started through the production launcher against a real
 * PostgreSQL with the least-privilege role of the application (docs/cortes/invoicing-credit-notes.md). Every token is made by the
 * production issuer; the institution, its charges, its payments, its invoices and its ranges are seeded by {@link InvoicingFixture}.
 * Each case asserts the status, the problem code, the body and the rows. The CAI, the RTN and the names are fictional and every
 * fiscal value is PROVISIONAL (risk R02).
 */
class CreditNoteEndpointsIT extends InvoicingFixture {

    private static final String INVOICES = "/api/v1/invoicing/invoices";
    private static final String NOTES = "/api/v1/invoicing/credit-notes";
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
        UUID payment = cashPaymentOf(pay, 0, "1650.00").id();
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

    private static HttpResponse<String> post(String invoice, String token, String key, String body) {
        return send("POST", INVOICES + "/" + invoice + "/credit-notes", token, key, body);
    }

    private static HttpResponse<String> get(String path, String token) {
        return send("GET", path, token, null, null);
    }

    private long notes(Invoiced i) throws SQLException {
        return scalar(i.pay().institution(), "select count(*) from invoicing_fiscal_document where institution_id = ? and "
                + "document_type = 'credit_note'", i.pay().institution());
    }

    // --- the acceptance criterion ---

    @Test
    void anAccountantCreditsPartOfAnInvoiceAndReadsTheNoteAndTheInvoiceBack() throws SQLException {
        Invoiced i = invoiced();
        String accountant = tokenOf(i.pay().accountant());

        HttpResponse<String> issued = post(i.invoiceId(), accountant, "note-1", body("amount_error", null, "500.00"));

        assertThat(issued.statusCode()).as(issued.body()).isEqualTo(201);
        assertThat(issued.headers().allValues("Cache-Control")).containsExactly("no-store");
        JsonNode note = HarnessProcess.json(issued);
        assertThat(note.propertyNames()).containsExactly("id", "documentType", "status", "caiRangeId", "number",
                "establishmentCode", "emissionPointCode", "typeCode", "sequenceNumber", "cai", "authorizedFrom",
                "authorizedTo", "issuanceDeadline", "issuedAt", "issuer", "receiverName", "receiverHasRtn", "subtotal",
                "discountTotal", "taxTotal", "grandTotal", "paymentId", "originalInvoiceId", "originalInvoiceNumber", "reason",
                "reasonText", "contentHash", "issuedBy", "lines");
        assertThat(note.get("number").asString()).isEqualTo("001-002-03-00000001");
        assertThat(note.get("documentType").asString()).isEqualTo("credit_note");
        assertThat(note.get("status").asString()).isEqualTo("issued");
        assertThat(note.get("originalInvoiceId").asString()).isEqualTo(i.invoiceId());
        assertThat(note.get("originalInvoiceNumber").asString()).isEqualTo("001-002-01-00000001");
        assertThat(note.get("paymentId").asString()).isEqualTo(i.payment().toString());
        assertThat(note.get("issuedBy").asString()).isEqualTo(i.pay().accountant().accountId().toString());
        assertThat(note.get("reason").asString()).isEqualTo("amount_error");
        assertThat(note.get("reasonText").isNull()).isTrue();
        assertThat(note.get("grandTotal").propertyNames()).containsExactly("amount", "currency");
        assertThat(note.get("grandTotal").get("amount").asString()).isEqualTo("500.00");
        assertThat(note.get("grandTotal").get("currency").asString()).isEqualTo("HNL");
        assertThat(note.get("taxTotal").get("amount").asString()).isEqualTo("45.45");
        assertThat(note.get("subtotal").get("amount").asString()).isEqualTo("454.55");
        assertThat(note.get("receiverHasRtn").asBoolean()).isTrue();
        JsonNode line = note.get("lines").get(0);
        assertThat(line.propertyNames()).containsExactly("lineNumber", "originalLineNumber", "chargeId", "description", "quantity",
                "unitPrice", "discountAmount", "taxRatePercent", "taxAmount", "lineTotal");
        assertThat(line.get("originalLineNumber").asInt()).isEqualTo(1);
        assertThat(line.get("lineTotal").get("amount").asString()).isEqualTo("500.00");
        assertThat(issued.body()).as("the RTN of the receiver is never returned").doesNotContain(RTN);
        String id = note.get("id").asString();

        HttpResponse<String> read = get(NOTES + "/" + id, accountant);
        assertThat(read.statusCode()).isEqualTo(200);
        assertThat(HarnessProcess.json(read).get("contentHash").asString()).isEqualTo(note.get("contentHash").asString());
        assertThat(read.body()).doesNotContain(RTN);

        JsonNode invoice = HarnessProcess.json(get(INVOICES + "/" + i.invoiceId(), accountant));
        assertThat(invoice.get("status").asString()).isEqualTo("credited");
        assertThat(invoice.get("lines").get(0).get("uncreditedTotal").get("amount").asString()).isEqualTo("1150.00");
        JsonNode listed = invoice.get("creditNotes").get(0);
        assertThat(listed.propertyNames()).containsExactly("id", "number", "issuedAt", "grandTotal", "reason");
        assertThat(listed.get("id").asString()).isEqualTo(id);
        assertThat(listed.get("grandTotal").get("amount").asString()).isEqualTo("500.00");

        assertThat(scalar(i.pay().institution(), "select count(*) from shared_audit_log where institution_id = ? and action = "
                + "'invoicing.credit-note.issued' and entity_id = ?", i.pay().institution(), id)).isOne();
        assertThat(scalar(i.pay().institution(), "select count(*) from ledger_transaction where institution_id = ? and kind = "
                + "'CREDIT_NOTE' and source_ref_id = ?", i.pay().institution(), UUID.fromString(id))).isOne();
        assertThat(scalar(i.pay().institution(), "select count(*) from payments_payment where institution_id = ? and "
                + "credit_note_id = ?", i.pay().institution(), UUID.fromString(id))).isOne();
    }

    // --- idempotency ---

    @Test
    void theSameKeyAnswersTheSameNoteAgainAndAnotherBodyIsRefused() throws SQLException {
        Invoiced i = invoiced();
        String accountant = tokenOf(i.pay().accountant());
        String id = HarnessProcess.json(post(i.invoiceId(), accountant, "note-1", body("amount_error", null, "500.00")))
                .get("id").asString();

        HttpResponse<String> replay = post(i.invoiceId(), accountant, "note-1", body("amount_error", null, "500.00"));
        assertThat(replay.statusCode()).isEqualTo(201);
        assertThat(HarnessProcess.json(replay).get("id").asString()).isEqualTo(id);
        assertProblem(post(i.invoiceId(), accountant, "note-1", body("amount_error", null, "501.00")), 422,
                "idempotency-payload-mismatch");

        assertThat(notes(i)).isOne();
        assertThat(scalar(i.pay().institution(), "select current_number from invoicing_cai_range where institution_id = ? and "
                + "document_type = 'credit_note'", i.pay().institution())).isOne();
    }

    // --- 400 ---

    @Test
    void aMissingKeyAndAMalformedBodyAreRefusedBeforeAnythingIsWritten() throws SQLException {
        Invoiced i = invoiced();
        String accountant = tokenOf(i.pay().accountant());
        String good = body("amount_error", null, "10.00");

        assertProblem(post(i.invoiceId(), accountant, null, good), 400, "idempotency-key-missing");
        assertProblem(post(i.invoiceId(), accountant, "has space", good), 400, "validation-failed");
        assertProblem(post(i.invoiceId(), accountant, "k-1", "{\"reason\":\"amount_error\"}"), 400, "validation-failed");
        assertProblem(post(i.invoiceId(), accountant, "k-2", "{\"lines\":[],\"reason\":\"amount_error\"}"), 400,
                "validation-failed");
        assertProblem(post(i.invoiceId(), accountant, "k-3", body("not_a_reason", null, "10.00")), 400, "validation-failed");
        assertProblem(post(i.invoiceId(), accountant, "k-4", body("amount_error", null, "10.001")), 400, "validation-failed");
        assertProblem(post(i.invoiceId(), accountant, "k-5", "{\"lines\":[{\"lineNumber\":1,\"amount\":{\"amount\":10.00,"
                + "\"currency\":\"HNL\"}}],\"reason\":\"amount_error\"}"), 400, "validation-failed");
        assertProblem(post(i.invoiceId(), accountant, "k-6", "{\"lines\":[{\"lineNumber\":0,\"amount\":{\"amount\":\"10.00\","
                + "\"currency\":\"HNL\"}}],\"reason\":\"amount_error\"}"), 400, "validation-failed");
        assertProblem(post(i.invoiceId(), accountant, "k-7", "{\"lines\":[{\"lineNumber\":1,\"amount\":{\"amount\":\"10.00\","
                + "\"currency\":\"EUR\"}}],\"reason\":\"amount_error\"}"), 400, "validation-failed");
        assertProblem(post(i.invoiceId(), accountant, "k-8", body("other", "x".repeat(501), "10.00")), 400, "validation-failed");
        assertProblem(post("not-a-uuid", accountant, "k-9", good), 400, "validation-failed");
        assertProblem(get(NOTES + "/not-a-uuid", accountant), 400, "validation-failed");

        assertThat(notes(i)).isZero();
    }

    // --- 401 / 403 / 404 ---

    @Test
    void withoutThePermissionToVoidOrWithoutACredentialTheRoutesAnswerUniformly() throws SQLException {
        Invoiced i = invoiced();
        String accountant = tokenOf(i.pay().accountant());
        String id = HarnessProcess.json(post(i.invoiceId(), accountant, "note-1", body("amount_error", null, "100.00")))
                .get("id").asString();
        String good = body("amount_error", null, "10.00");
        String cashier = tokenOf(i.pay().cashier());
        String administrator = tokenOf(i.pay().administrator());
        String coordinator = token(i.pay().institution(), "academic_coordinator");
        String auditor = token(i.pay().institution(), "auditor");

        assertProblem(post(i.invoiceId(), cashier, "k-1", good), 403, "forbidden");
        assertProblem(post(i.invoiceId(), administrator, "k-2", good), 403, "forbidden");
        assertProblem(post(i.invoiceId(), auditor, "k-3", good), 403, "forbidden");
        assertProblem(post(i.invoiceId(), coordinator, "k-4", good), 403, "forbidden");
        assertProblem(get(NOTES + "/" + id, coordinator), 403, "forbidden");
        assertThat(get(NOTES + "/" + id, cashier).statusCode()).as("the cashier of the payment reads the note").isEqualTo(200);
        assertThat(get(NOTES + "/" + id, auditor).statusCode()).isEqualTo(200);
        assertProblem(post(i.invoiceId(), null, "k-5", good), 401, "authentication-required");
        assertProblem(get(NOTES + "/" + id, null), 401, "authentication-required");
        assertThat(notes(i)).as("only the note of the accountant").isOne();
    }

    @Test
    void anInvoiceOrANoteOfAnotherInstitutionIsAsAbsentAsOneThatDoesNotExist() throws SQLException {
        Invoiced a = invoiced();
        Invoiced b = invoiced();
        String accountantOfA = tokenOf(a.pay().accountant());
        String id = HarnessProcess.json(post(a.invoiceId(), accountantOfA, "note-1", body("amount_error", null, "100.00")))
                .get("id").asString();
        String accountantOfB = tokenOf(b.pay().accountant());

        assertProblem(post(a.invoiceId(), accountantOfB, "x-1", body("amount_error", null, "10.00")), 404, "resource-not-found");
        assertProblem(post(UUID.randomUUID().toString(), accountantOfB, "x-2", body("amount_error", null, "10.00")), 404,
                "resource-not-found");
        assertProblem(get(NOTES + "/" + id, accountantOfB), 404, "resource-not-found");
        assertProblem(get(NOTES + "/" + UUID.randomUUID(), accountantOfA), 404, "resource-not-found");
        assertThat(notes(a)).isOne();
        assertThat(notes(b)).isZero();
    }

    @Test
    void aCashierDoesNotReadTheNoteOfThePaymentOfAnotherCashier() throws SQLException {
        Invoiced i = invoiced();
        String id = HarnessProcess.json(post(i.invoiceId(), tokenOf(i.pay().accountant()), "note-1",
                body("amount_error", null, "100.00"))).get("id").asString();

        assertProblem(get(NOTES + "/" + id, tokenOf(i.pay().otherCashier())), 404, "resource-not-found");
    }

    // --- 403 / 409 / 422: every rejection has its own problem ---

    @Test
    void everyRefusalOfTheRulesHasItsOwnProblemCodeAndWritesNothing() throws SQLException {
        Invoiced i = invoiced();
        String accountant = tokenOf(i.pay().accountant());
        UUID accountant2 = UUID.randomUUID();
        StaffRoleFixtures.committed(i.pay().institution(), accountant2, "accounting");

        assertProblem(post(i.invoiceId(), accountant, "k-1", body("amount_error", null, "1650.01")), 422,
                "credit-note-exceeds-uncredited");
        assertProblem(post(i.invoiceId(), accountant, "k-2", body("other", null, "10.00")), 422, "credit-note-reason-required");
        assertProblem(post(i.invoiceId(), accountant, "k-3", "{\"lines\":[{\"lineNumber\":9,\"amount\":{\"amount\":\"10.00\","
                + "\"currency\":\"HNL\"}}],\"reason\":\"amount_error\"}"), 422, "invalid-fiscal-document");
        assertProblem(post(i.invoiceId(), accountant, "k-4", "{\"lines\":[{\"lineNumber\":1,\"amount\":{\"amount\":\"10.00\","
                + "\"currency\":\"USD\"}}],\"reason\":\"amount_error\"}"), 422, "invalid-fiscal-document");
        assertThat(notes(i)).isZero();

        // The person who issued the invoice cannot credit it: here an accountant issued it.
        Pay pay = seedInvoicing(1);
        activeNoteRange(pay, EST, POINT, 1, 1000, today().plusDays(300));
        UUID payment = cashPaymentOf(pay, 0, "1650.00").id();
        String invoice = issueInvoice().issue(pay.accountant(), request(), "inv-self", payment, EST, POINT).id().toString();
        assertProblem(post(invoice, tokenOf(pay.accountant()), "k-5", body("amount_error", null, "10.00")), 403,
                "credit-note-same-actor");
        assertThat(scalar(pay.institution(), "select count(*) from invoicing_fiscal_document where institution_id = ? and "
                + "document_type = 'credit_note'", pay.institution())).isZero();
        assertThat(scalar(pay.institution(), "select current_number from invoicing_cai_range where institution_id = ? and "
                + "document_type = 'credit_note'", pay.institution())).isZero();
    }

    @Test
    void withoutAnActiveRangeOfNotesTheRefusalIsAConflictAndNoNumberIsConsumed() throws SQLException {
        Pay pay = seedInvoicing(1);
        Invoiced i = invoicedBy(pay);

        assertProblem(post(i.invoiceId(), tokenOf(pay.accountant()), "k-1", body("amount_error", null, "10.00")), 409,
                "no-active-cai-range");

        assertThat(notes(i)).isZero();
        assertThat(scalar(pay.institution(), "select count(*) from ledger_transaction where institution_id = ? and kind = "
                + "'CREDIT_NOTE'", pay.institution())).isZero();
    }

    // --- the credit row is a payment that the payments routes list and read ---

    @Test
    void theCreditRowOfANoteIsListedAndReadWithTheMethodCreditNoteAndTheListFilterAcceptsIt() throws SQLException {
        Invoiced i = invoiced();
        String accountant = tokenOf(i.pay().accountant());
        String note = HarnessProcess.json(post(i.invoiceId(), accountant, "note-1", body("amount_error", null, "500.00")))
                .get("id").asString();
        String student = i.pay().student(0).toString();
        String credit = String.valueOf(scalarText(i, "select id::text from payments_payment where institution_id = ? and "
                + "credit_note_id = ?", UUID.fromString(note)));

        JsonNode filtered = HarnessProcess.json(get("/api/v1/payments?method=CREDIT_NOTE&studentId=" + student, accountant));
        assertThat(filtered.get("total").asLong()).isOne();
        assertThat(filtered.get("items").get(0).get("id").asString()).isEqualTo(credit);
        assertThat(filtered.get("items").get(0).get("method").asString()).isEqualTo("CREDIT_NOTE");
        assertThat(filtered.get("items").get(0).get("status").asString()).isEqualTo("confirmed");
        JsonNode all = HarnessProcess.json(get("/api/v1/payments?studentId=" + student, accountant));
        assertThat(all.get("total").asLong()).as("the cash payment and the credit").isEqualTo(2);
        assertThat(all.get("items").findValuesAsString("method")).containsExactlyInAnyOrder("CASH", "CREDIT_NOTE");

        HttpResponse<String> detail = get("/api/v1/payments/" + credit, accountant);
        assertThat(detail.statusCode()).as(detail.body()).isEqualTo(200);
        assertThat(HarnessProcess.json(detail).get("method").asString()).isEqualTo("CREDIT_NOTE");
        assertThat(HarnessProcess.json(detail).get("amount").get("amount").asString()).isEqualTo("500.00");
        assertProblem(get("/api/v1/payments?method=OTHER", accountant), 400, "validation-failed");
    }

    private String scalarText(Invoiced i, String sql, Object... parameters) throws SQLException {
        return text(i.pay(), sql, i.pay().institution(), parameters[0]);
    }
}
