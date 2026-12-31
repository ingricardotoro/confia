package com.confia.bootstrap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.fail;

import com.confia.shared.web.openapi.ContractSchemas;
import java.io.IOException;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/**
 * Specs/build-integrity, requirements "El OpenAPI generado coincide con la instantánea aprobada"
 * and "Esquemas transversales del contrato presentes desde el primer documento"
 * (frontend-monorepo-and-contracts-pipeline, design.md decisions 1, 2 and 4; tasks 1.3 and 1.4).
 *
 * <p>Each web process publishes its own document, generated from its real entry point with the
 * {@code local} profile. The document is normalized (keys sorted, fixed indentation, LF line
 * endings, no {@code servers} block, which depends on the random port) and compared byte for byte
 * with the approved snapshot committed under {@code apps/api/openapi/}.
 *
 * <p><b>This test never overwrites a snapshot on its own.</b> Updating one takes the explicit
 * {@value #UPDATE_PROPERTY} property, and even then the test fails, so the flag can never be left
 * on in CI to approve a contract change unseen. The generated document is always written to
 * {@code target/openapi/}, which CI publishes as an artifact.
 */
class OpenApiContractSnapshotTest {

    static final String UPDATE_PROPERTY = "confia.openapi.update";

    private static final Path SNAPSHOT_DIRECTORY = Path.of("..", "openapi");
    private static final Path GENERATED_DIRECTORY = Path.of("target", "openapi");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    @ParameterizedTest
    @ValueSource(strings = {"admin", "portal"})
    void eachProcessPublishesExactlyItsApprovedSnapshot(String appProfile) throws IOException {
        verifyAgainstSnapshot(appProfile, normalizedDocumentOf(appProfile), SNAPSHOT_DIRECTORY,
                GENERATED_DIRECTORY, Boolean.getBoolean(UPDATE_PROPERTY));
    }

    /**
     * The negative control of the gate above (ADR-0018: a check that never fails protects nothing;
     * task 1.4's mandatory demonstration, kept as a permanent test instead of a one-off run). The
     * same comparison, over a copy of the approved snapshot altered by hand in a temporary
     * directory: it must fail naming the document and the first JSON path that differs, and it
     * must leave the altered snapshot exactly as it found it.
     */
    @Test
    void aSnapshotAlteredByHandFailsNamingTheFirstDifferenceAndIsLeftUntouched(
            @TempDir Path temporary) throws IOException {
        String generated = Files.readString(SNAPSHOT_DIRECTORY.resolve(fileNameOf("admin")),
                StandardCharsets.UTF_8);
        String altered = generated.replace("\"CONFIA admin API\"", "\"Tampered title\"");
        assertThat(altered).as("the alteration must actually change the snapshot")
                .isNotEqualTo(generated);
        Path snapshotDirectory = Files.createDirectories(temporary.resolve("openapi"));
        Path snapshot = snapshotDirectory.resolve(fileNameOf("admin"));
        Files.writeString(snapshot, altered, StandardCharsets.UTF_8);

        assertThatThrownBy(() -> verifyAgainstSnapshot("admin", generated, snapshotDirectory,
                temporary.resolve("generated"), false))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("the admin OpenAPI document differs")
                .hasMessageContaining("first at $.info.title");
        assertThat(Files.readString(snapshot, StandardCharsets.UTF_8))
                .as("the comparison must never rewrite the snapshot")
                .isEqualTo(altered);
    }

    /** Updating a snapshot rewrites it and still fails, so the flag can never pass silently. */
    @Test
    void theUpdateFlagRewritesTheSnapshotAndStillFails(@TempDir Path temporary)
            throws IOException {
        String generated = Files.readString(SNAPSHOT_DIRECTORY.resolve(fileNameOf("admin")),
                StandardCharsets.UTF_8);
        Path snapshotDirectory = Files.createDirectories(temporary.resolve("openapi"));
        Path snapshot = snapshotDirectory.resolve(fileNameOf("admin"));
        Files.writeString(snapshot, "{}\n", StandardCharsets.UTF_8);

        assertThatThrownBy(() -> verifyAgainstSnapshot("admin", generated, snapshotDirectory,
                temporary.resolve("generated"), true))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("was rewritten because -D" + UPDATE_PROPERTY + "=true");
        assertThat(Files.readString(snapshot, StandardCharsets.UTF_8)).isEqualTo(generated);
    }

    /**
     * The gate itself. Always writes the generated document to {@code generatedDirectory}; with
     * {@code update}, rewrites the snapshot and fails; without a snapshot, fails printing the
     * generated document so it can be reviewed and committed; otherwise compares byte for byte and,
     * on a difference, fails naming only the first JSON path that differs.
     */
    private static void verifyAgainstSnapshot(String appProfile, String generated,
            Path snapshotDirectory, Path generatedDirectory, boolean update) throws IOException {
        Path snapshot = snapshotDirectory.resolve(fileNameOf(appProfile));
        Path generatedFile = generatedDirectory.resolve(fileNameOf(appProfile));
        Files.createDirectories(generatedDirectory);
        Files.writeString(generatedFile, generated, StandardCharsets.UTF_8);

        if (update) {
            Files.createDirectories(snapshotDirectory);
            Files.writeString(snapshot, generated, StandardCharsets.UTF_8);
            fail("%s was rewritten because -D%s=true is set; review the diff, commit it and run "
                    + "again without the property", snapshot, UPDATE_PROPERTY);
        }
        if (!Files.exists(snapshot)) {
            // The first snapshot of a process: printed whole so it can be reviewed and committed.
            // The document carries no secret; it is the public contract of the process.
            fail("no approved snapshot at %s yet. Generated document, to review and commit:%n%s",
                    snapshot, generated);
        }
        String approved = Files.readString(snapshot, StandardCharsets.UTF_8);
        if (!approved.equals(generated)) {
            fail("the %s OpenAPI document differs from its approved snapshot %s, first at %s. The "
                    + "generated document is in %s; if the change is intended, update the "
                    + "snapshot with -D%s=true and commit it", appProfile, snapshot,
                    firstDifference(parse(approved), parse(generated), "$"), generatedFile,
                    UPDATE_PROPERTY);
        }
    }

    @Test
    void theTwoProcessesPublishTwoDistinctDocumentsAndThePortalServesNoAdminPath() {
        Map<String, Object> admin = parse(normalizedDocumentOf("admin"));
        Map<String, Object> portal = parse(normalizedDocumentOf("portal"));

        assertThat(portal).isNotEqualTo(admin);
        assertThat(titleOf(admin)).isEqualTo(ConfiaApplication.ADMIN_API_TITLE);
        assertThat(titleOf(portal)).isEqualTo(ConfiaApplication.PORTAL_API_TITLE);
        // Disjointness, not doesNotContainAnyElementsOf: AssertJ rejects an empty iterable there.
        // Non-vacuous since the first controller: the administrative document holds a path (the
        // portal still holds none, so the check says that no path of the one is in the other).
        assertThat(pathsOf(admin)).as("non-vacuous: the administrative document has its operation")
                .isNotEmpty();
        assertThat(Collections.disjoint(pathsOf(portal), pathsOf(admin)))
                .as("no operation of the administrative process may be served by the portal")
                .isTrue();
    }

    @Test
    void theNormalizedDocumentIsDeterministic() {
        assertThat(normalizedDocumentOf("admin"))
                .as("two generations of the same process must give the same bytes (probe S2)")
                .isEqualTo(normalizedDocumentOf("admin"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"admin", "portal"})
    void moneyTravelsAsTwoRequiredStringsAndNeverAsANumber(String appProfile) {
        Map<String, Object> money = schemaOf(parse(normalizedDocumentOf(appProfile)),
                ContractSchemas.MONEY);

        Map<String, Object> properties = asMap(money.get("properties"));
        assertThat(properties).containsOnlyKeys("amount", "currency");
        assertThat(typeOf(asMap(properties.get("amount")))).isEqualTo("string");
        assertThat(typeOf(asMap(properties.get("currency")))).isEqualTo("string");
        assertThat(asList(money.get("required"))).containsExactlyInAnyOrder("amount", "currency");
        assertThat(properties.values().stream().map(value -> typeOf(asMap(value))))
                .as("no property of the amount may be a JSON number")
                .doesNotContain("number", "integer");
    }

    @ParameterizedTest
    @ValueSource(strings = {"admin", "portal"})
    void problemDetailDeclaresTheRfc9457FieldsAndTheTraceId(String appProfile) {
        Map<String, Object> problemDetail = schemaOf(parse(normalizedDocumentOf(appProfile)),
                ContractSchemas.PROBLEM_DETAIL);

        assertThat(asMap(problemDetail.get("properties"))).containsOnlyKeys("type", "title",
                "status", "detail", "instance", "traceId", "errors");
    }

    /**
     * WE38 and BI26: {@code errors}, the RFC 9457 extension member of a {@code validation-failed}
     * response, is declared by the schema in both documents: an optional array of objects with a
     * {@code field} and a {@code reason}, both text, and nothing else.
     */
    @ParameterizedTest
    @ValueSource(strings = {"admin", "portal"})
    void problemDetailDeclaresErrorsAsAnOptionalArrayOfFieldAndReason(String appProfile) {
        Map<String, Object> problemDetail = schemaOf(parse(normalizedDocumentOf(appProfile)),
                ContractSchemas.PROBLEM_DETAIL);

        Map<String, Object> errors = asMap(asMap(problemDetail.get("properties")).get("errors"));
        assertThat(typeOf(errors)).isEqualTo("array");
        Map<String, Object> item = asMap(errors.get("items"));
        assertThat(typeOf(item)).isEqualTo("object");
        Map<String, Object> itemProperties = asMap(item.get("properties"));
        assertThat(itemProperties).containsOnlyKeys("field", "reason");
        assertThat(typeOf(asMap(itemProperties.get("field")))).isEqualTo("string");
        assertThat(typeOf(asMap(itemProperties.get("reason")))).isEqualTo("string");
        assertThat(asList(item.get("required"))).containsExactlyInAnyOrder("field", "reason");
        assertThat(problemDetail.get("required"))
                .as("errors is optional: only a validation failure carries it").isNull();
    }

    // --- The first operation of production (decision 13; BI24 to BI27, WE39) ---

    private static final String SESSION_PATH = "/api/v1/auth/sessions/current";
    private static final String LOGIN_PATH = "/api/v1/auth/sessions";
    private static final String REFRESH_PATH = "/api/v1/auth/sessions/refresh";
    private static final String ROLES_PATH = "/api/v1/identity/roles";

    @Test
    void theAdministrativeDocumentHoldsExactlyTheLoginTheSessionTheSecondFactorTheRolesReportTheAcademicStructureAndTheStudentRegistryOperations() {
        Map<String, Object> admin = parse(normalizedDocumentOf("admin"));

        assertThat(pathsOf(admin)).containsExactlyInAnyOrder(LOGIN_PATH, SESSION_PATH,
                "/api/v1/auth/mfa/verifications", "/api/v1/auth/mfa/enrollments", REFRESH_PATH,
                ROLES_PATH, "/api/v1/organization/academic-years",
                "/api/v1/organization/academic-years/{id}", "/api/v1/organization/modalities",
                "/api/v1/organization/modalities/{id}", "/api/v1/organization/grades",
                "/api/v1/organization/grades/{id}", "/api/v1/organization/sections",
                "/api/v1/organization/sections/{id}", "/api/v1/catalog/payment-concepts",
                "/api/v1/catalog/payment-concepts/{id}", "/api/v1/catalog/price-lists",
                "/api/v1/catalog/price-lists/{id}", "/api/v1/catalog/price-lists/{id}/items",
                "/api/v1/catalog/tax-rates", "/api/v1/catalog/tax-rates/{id}", "/api/v1/catalog/tax-rates/{id}/periods",
                "/api/v1/charges/plans", "/api/v1/charges/plans/{id}", "/api/v1/charges/plans/{id}/items",
                "/api/v1/charges/plans/{id}/items/{itemId}", "/api/v1/charges/plans/{id}/accrual-periods",
                "/api/v1/charges/plans/{id}/accrual-preview", "/api/v1/charges/plans/{id}/accrual-runs",
                "/api/v1/charges/plans/{planId}/simulation",
                "/api/v1/charges/accrual-runs", "/api/v1/charges/accrual-runs/{runId}",
                "/api/v1/charges/students/{studentId}/statement", "/api/v1/charges/students/{studentId}/charges",
                "/api/v1/charges/{chargeId}/void", "/api/v1/charges/manual-charge-requests",
                "/api/v1/charges/manual-charge-requests/{id}", "/api/v1/charges/manual-charge-requests/{id}/approve",
                "/api/v1/charges/manual-charge-requests/{id}/reject", "/api/v1/charges/adjustment-requests",
                "/api/v1/charges/adjustment-requests/{id}", "/api/v1/charges/adjustment-requests/{id}/approve",
                "/api/v1/charges/adjustment-requests/{id}/reject", "/api/v1/charges/integrity-runs",
                "/api/v1/charges/integrity-runs/latest", "/api/v1/charges/integrity-runs/{runId}",
                "/api/v1/charges/posting-accounts",
                "/api/v1/cashbox/sessions", "/api/v1/cashbox/sessions/current", "/api/v1/cashbox/sessions/{sessionId}",
                "/api/v1/cashbox/sessions/{sessionId}/movements", "/api/v1/cashbox/sessions/{sessionId}/close", "/api/v1/cashbox/sessions/{sessionId}/approve",
                "/api/v1/payments", "/api/v1/payments/posting-accounts", "/api/v1/payments/{id}", "/api/v1/payments/credit", "/api/v1/payments/credit-applications", "/api/v1/payments/credit-transfers", "/api/v1/payments/credit-transfers/siblings", "/api/v1/payments/credit-transfers/{id}", "/api/v1/payments/credit-transfers/{id}/approve", "/api/v1/payments/credit-transfers/{id}/reject", "/api/v1/payments/credit-refunds", "/api/v1/payments/credit-refunds/{id}", "/api/v1/payments/credit-refunds/{id}/approve", "/api/v1/payments/credit-refunds/{id}/reject", "/api/v1/payments/credit-refunds/{id}/cancel", "/api/v1/payments/credit-refunds/{id}/deliver-cash", "/api/v1/payments/credit-refunds/{id}/deliver-transfer", "/api/v1/payments/{paymentId}/reversal-requests", "/api/v1/payments/reversal-requests",
                "/api/v1/payments/reversal-requests/{id}", "/api/v1/payments/reversal-requests/{id}/approve",
                "/api/v1/payments/reversal-requests/{id}/reject", "/api/v1/payments/{id}/confirm",
                "/api/v1/payments/{id}/reject",
                "/api/v1/scholarships", "/api/v1/scholarships/{id}", "/api/v1/scholarships/{id}/deactivate",
                "/api/v1/scholarships/{id}/reactivate", "/api/v1/scholarship-awards", "/api/v1/scholarship-awards/{id}",
                "/api/v1/scholarship-awards/{id}/approve", "/api/v1/scholarship-awards/{id}/reject",
                "/api/v1/scholarship-awards/{id}/revoke",
                "/api/v1/scholarships/discounts", "/api/v1/scholarships/discounts/{id}", "/api/v1/scholarships/discounts/{id}/deactivate",
                "/api/v1/scholarships/discounts/{id}/reactivate", "/api/v1/scholarships/discounts/{id}/approve",
                "/api/v1/scholarships/discounts/{id}/reject", "/api/v1/scholarships/discount-assignments",
                "/api/v1/scholarships/discount-assignments/{id}", "/api/v1/scholarships/discount-assignments/{id}/approve",
                "/api/v1/scholarships/discount-assignments/{id}/reject", "/api/v1/scholarships/discount-assignments/{id}/revoke",
                "/api/v1/ledger/accounts", "/api/v1/ledger/accounts/{id}",
                "/api/v1/invoicing/cai-ranges", "/api/v1/invoicing/cai-ranges/{id}",
                "/api/v1/invoicing/cai-ranges/{id}/activation", "/api/v1/invoicing/cai-ranges/{id}/suspension",
                "/api/v1/invoicing/invoices", "/api/v1/invoicing/invoices/{id}",
                "/api/v1/invoicing/invoices/{id}/credit-notes", "/api/v1/invoicing/credit-notes/{id}",
                "/api/v1/invoicing/invoices/{id}/void-requests", "/api/v1/invoicing/void-requests",
                "/api/v1/invoicing/void-requests/{id}", "/api/v1/invoicing/void-requests/{id}/approval",
                "/api/v1/invoicing/void-requests/{id}/rejection",
                "/api/v1/invoicing/sequence-continuity", "/api/v1/invoicing/sequence-continuity/{id}",
                "/api/v1/collections/dunning-rules", "/api/v1/collections/dunning-rules/{id}",
                "/api/v1/collections/dunning-rules/{id}/activation", "/api/v1/collections/dunning-rules/{id}/discard",
                "/api/v1/collections/dunning-simulation",
                "/api/v1/students", "/api/v1/students/{id}",
                "/api/v1/enrollments", "/api/v1/enrollments/{id}", "/api/v1/enrollments/{id}/transfer",
                "/api/v1/enrollments/{id}/exit", "/api/v1/enrollments/{id}/booklet-number", "/api/v1/students/{studentId}/enrollments", "/api/v1/guardians",
                "/api/v1/guardians/{id}", "/api/v1/guardians/{id}/consents", "/api/v1/students/{studentId}/guardians",
                "/api/v1/imports", "/api/v1/imports/students/simulate", "/api/v1/imports/students/apply",
                "/api/v1/imports/guardians/simulate", "/api/v1/imports/guardians/apply",
                "/api/v1/imports/guardian-links/simulate", "/api/v1/imports/guardian-links/apply",
                "/api/v1/imports/enrollments/simulate", "/api/v1/imports/enrollments/apply",
                "/api/v1/imports/reconciliations", "/api/v1/imports/reconciliations/preview");
        Map<String, Object> refresh = asMap(asMap(asMap(admin.get("paths")).get(REFRESH_PATH))
                .get("post"));
        assertThat(asMap(refresh.get("responses"))).containsOnlyKeys("200", "401", "403", "429", "503");
        assertThat(asList(refresh.get("parameters"))).as("the session cookie and the CSRF header")
                .extracting(parameter -> asMap(parameter).get("name"))
                .containsExactlyInAnyOrder("__Secure-confia_admin_sid", "X-CSRF-Token");
        assertThat(refresh).as("the credential is the cookie, not a bearer token")
                .doesNotContainKey("security");
        for (String route : List.of("/api/v1/auth/mfa/verifications", "/api/v1/auth/mfa/enrollments")) {
            Map<String, Object> post = asMap(asMap(asMap(admin.get("paths")).get(route)).get("post"));
            assertThat(asList(post.get("security"))).as("a restricted token in the bearer header").hasSize(1);
            assertThat(asMap(post.get("responses"))).containsKeys("401", "403", "429");
        }
        Map<String, Object> path = asMap(asMap(admin.get("paths")).get(SESSION_PATH));
        assertThat(path).as("the read and the closing of the current session, and no other method")
                .containsOnlyKeys("get", "delete");
        Map<String, Object> closing = asMap(path.get("delete"));
        assertThat(asMap(closing.get("responses"))).containsOnlyKeys("204", "403", "429", "503");
        assertThat(asList(closing.get("parameters")))
                .extracting(parameter -> asMap(parameter).get("name"))
                .containsExactlyInAnyOrder("__Secure-confia_admin_sid", "X-CSRF-Token");
        assertThat(closing).as("the credential is the cookie").doesNotContainKey("security");
        Map<String, Object> closingAll = asMap(asMap(asMap(admin.get("paths")).get(LOGIN_PATH))
                .get("delete"));
        assertThat(asMap(closingAll.get("responses")))
                .containsOnlyKeys("204", "401", "403", "429", "503");
        assertThat(asList(closingAll.get("security"))).as("a bearer token, and no CSRF token").hasSize(1);
        assertThat(closingAll.get("parameters")).isNull();
        Map<String, Object> operation = asMap(path.get("get"));
        assertThat(asMap(operation.get("responses")))
                .as("exactly the approved responses: no 403, no 429, nothing the translator adds")
                .containsOnlyKeys("200", "401", "500");
        assertThat(asList(operation.get("security"))).hasSize(1);
        assertThat(asMap(asList(operation.get("security")).get(0))).containsOnlyKeys("bearerAuth");
        assertThat(operation.get("parameters")).as("no parameter: the actor is the token").isNull();
        assertThat(operation.get("requestBody")).as("a read has no body").isNull();
    }

    @Test
    void theErrorResponsesArePlainProblemDetailsAndTheSuccessIsTheDtoInJson() {
        Map<String, Object> responses = asMap(asMap(asMap(asMap(parse(
                normalizedDocumentOf("admin")).get("paths")).get(SESSION_PATH)).get("get"))
                .get("responses"));

        for (String code : List.of("401", "500")) {
            Map<String, Object> content = asMap(asMap(responses.get(code)).get("content"));
            assertThat(content).as("the %s response", code).containsOnlyKeys("application/problem+json");
            assertThat(asMap(asMap(content.get("application/problem+json")).get("schema")))
                    .containsEntry("$ref", "#/components/schemas/ProblemDetail");
        }
        Map<String, Object> success = asMap(asMap(responses.get("200")).get("content"));
        assertThat(success).containsOnlyKeys("application/json");
        assertThat(asMap(asMap(success.get("application/json")).get("schema")))
                .containsEntry("$ref", "#/components/schemas/CurrentSessionResponse");
    }

    @Test
    void theCreditNoteRequestLinesAreTheirOwnSchemaOfLineNumberAndAmount() {
        Map<String, Object> document = parse(normalizedDocumentOf("admin"));
        Map<String, Object> lines = asMap(asMap(schemaOf(document, "IssueCreditNoteRequest")
                .get("properties")).get("lines"));

        assertThat(lines).containsEntry("type", "array").containsEntry("minItems", 1)
                .containsEntry("maxItems", 100).doesNotContainKeys("minLength", "maxLength");
        assertThat(asMap(lines.get("items")))
                .containsEntry("$ref", "#/components/schemas/IssueCreditNoteLine");
        Map<String, Object> line = schemaOf(document, "IssueCreditNoteLine");
        assertThat(asMap(line.get("properties"))).containsOnlyKeys("lineNumber", "amount");
        assertThat(asList(line.get("required"))).containsExactlyInAnyOrder("lineNumber", "amount");
        assertThat(asMap(schemaOf(document, "Line").get("properties"))).containsKey("outcome");
    }

    @Test
    void theInvoiceVoidRoutesDeclareTheirPermissionsKeysResponsesAndSchemas() {
        Map<String, Object> document = parse(normalizedDocumentOf("admin"));
        Map<String, Object> paths = asMap(document.get("paths"));

        Map<String, Object> request = asMap(asMap(paths.get("/api/v1/invoicing/invoices/{id}/void-requests")).get("post"));
        assertThat(request.get("operationId")).isEqualTo("requestInvoiceVoid");
        assertThat(request.get("x-required-permission")).as("the cashier asks").isEqualTo("invoicing:request-void");
        assertThat(asList(request.get("x-or-required-permissions"))).as("accounting and the Super Administrator ask too")
                .containsExactly("invoicing:void");
        assertThat(asMap(request.get("responses"))).containsOnlyKeys("201", "400", "401", "403", "404", "409", "422", "500");
        assertThat(asList(request.get("parameters"))).extracting(parameter -> asMap(parameter).get("name"))
                .contains("Idempotency-Key");
        assertThat(asMap(asMap(asMap(asMap(request.get("requestBody")).get("content")).get("application/json")).get("schema")))
                .containsEntry("$ref", "#/components/schemas/RequestInvoiceVoidRequest");
        Map<String, Object> body = schemaOf(document, "RequestInvoiceVoidRequest");
        assertThat(asMap(body.get("properties"))).containsOnlyKeys("reason", "reasonText");
        assertThat(asList(body.get("required"))).containsExactlyInAnyOrder("reason", "reasonText");
        Map<String, Object> text = asMap(asMap(body.get("properties")).get("reasonText"));
        assertThat(text).containsEntry("minLength", 20).containsEntry("maxLength", 500);

        for (String decision : List.of("approval", "rejection")) {
            Map<String, Object> operation = asMap(asMap(paths.get("/api/v1/invoicing/void-requests/{id}/" + decision)).get("post"));
            assertThat(operation.get("operationId")).isEqualTo(decision.equals("approval") ? "approveInvoiceVoid" : "rejectInvoiceVoid");
            assertThat(operation.get("x-required-permission")).isEqualTo("invoicing:void");
            assertThat(operation).as("only the request names the alternative permission").doesNotContainKey("x-or-required-permissions");
            assertThat(operation.get("requestBody")).as("a decision takes no body").isNull();
            assertThat(asMap(operation.get("responses"))).containsOnlyKeys("200", "400", "401", "403", "404", "409", "422", "500");
            assertThat(asList(operation.get("parameters"))).extracting(parameter -> asMap(parameter).get("name"))
                    .containsExactlyInAnyOrder("id", "Idempotency-Key");
        }

        Map<String, Object> list = asMap(asMap(paths.get("/api/v1/invoicing/void-requests")).get("get"));
        assertThat(list.get("operationId")).isEqualTo("listInvoiceVoidRequests");
        assertThat(list.get("x-required-permission")).isEqualTo("invoicing:read");
        assertThat(asMap(list.get("responses"))).containsOnlyKeys("200", "400", "401", "403", "500");
        assertThat(asList(list.get("parameters"))).extracting(parameter -> asMap(parameter).get("name"))
                .containsExactlyInAnyOrder("status", "invoiceId", "sort", "page", "size");
        Map<String, Object> status = asList(list.get("parameters")).stream().map(parameter -> asMap(parameter))
                .filter(parameter -> "status".equals(parameter.get("name"))).findFirst().orElseThrow();
        assertThat(asMap(status.get("schema"))).as("anchored: a client that validates the contract accepts what the server accepts")
                .containsEntry("pattern", "^(PENDING|APPROVED|REJECTED|EXPIRED)$");
        assertThat((String) status.get("description")).as("the values are uppercase").contains("uppercase");
        Map<String, Object> detail = asMap(asMap(paths.get("/api/v1/invoicing/void-requests/{id}")).get("get"));
        assertThat(detail.get("operationId")).isEqualTo("getInvoiceVoidRequest");
        assertThat(detail.get("x-required-permission")).isEqualTo("invoicing:read");
        assertThat(asMap(detail.get("responses"))).containsOnlyKeys("200", "400", "401", "403", "404", "500");

        Map<String, Object> response = schemaOf(document, "InvoiceVoidRequestResponse");
        assertThat(asMap(response.get("properties"))).containsOnlyKeys("id", "invoiceId", "invoiceNumber", "paymentId", "issuedBy",
                "reason", "reasonText", "requestedBy", "requestedAt", "expiresAt", "status", "decision");
        assertThat(asList(response.get("required"))).as("the decision is optional").doesNotContain("decision");
        assertThat(asMap(schemaOf(document, "InvoiceVoidDecisionResponse").get("properties")))
                .containsOnlyKeys("outcome", "decidedBy", "decidedAt");
        assertThat(asMap(schemaOf(document, "InvoiceVoidRequestPageResponse").get("properties")))
                .containsOnlyKeys("items", "total", "page", "size");
        Map<String, Object> invoice = schemaOf(document, "InvoiceResponse");
        assertThat(asMap(invoice.get("properties"))).as("the detail of an invoice gains its void request").containsKey("voidRequest");
        assertThat(asList(invoice.get("required"))).as("added without breaking a client written before").doesNotContain("voidRequest");
    }

    @Test
    void theSequenceContinuityRoutesAreReadOnlyNeedBothPermissionsAndNeverCarryTheTextOfAReason() {
        Map<String, Object> document = parse(normalizedDocumentOf("admin"));
        Map<String, Object> paths = asMap(document.get("paths"));

        Map<String, Object> list = asMap(asMap(paths.get("/api/v1/invoicing/sequence-continuity")).get("get"));
        assertThat(asMap(paths.get("/api/v1/invoicing/sequence-continuity"))).containsOnlyKeys("get");
        assertThat(list.get("operationId")).isEqualTo("listSequenceContinuity");
        assertThat(list.get("x-required-permission")).isEqualTo("reporting:read");
        assertThat(asList(list.get("x-also-required-permissions"))).containsExactly("invoicing:export");
        assertThat(asMap(list.get("responses"))).containsOnlyKeys("200", "400", "401", "403", "500");
        assertThat(asList(list.get("parameters"))).extracting(parameter -> asMap(parameter).get("name"))
                .containsExactlyInAnyOrder("page", "size", "sort", "documentType", "status");
        Map<String, Object> detail = asMap(asMap(paths.get("/api/v1/invoicing/sequence-continuity/{id}")).get("get"));
        assertThat(asMap(paths.get("/api/v1/invoicing/sequence-continuity/{id}"))).containsOnlyKeys("get");
        assertThat(detail.get("operationId")).isEqualTo("getSequenceContinuity");
        assertThat(detail.get("x-required-permission")).isEqualTo("reporting:read");
        assertThat(asList(detail.get("x-also-required-permissions"))).containsExactly("invoicing:export");
        assertThat(asMap(detail.get("responses"))).containsOnlyKeys("200", "400", "401", "403", "404", "500");
        assertThat(asList(detail.get("parameters"))).extracting(parameter -> asMap(parameter).get("name"))
                .containsExactlyInAnyOrder("id", "page", "size", "sort");

        assertThat(asMap(schemaOf(document, "VoidedNumberResponse").get("properties")))
                .containsOnlyKeys("documentId", "sequenceNumber", "documentNumber", "issuedAt", "justified", "decision");
        assertThat(asMap(schemaOf(document, "ApprovedDecision").get("properties")))
                .containsOnlyKeys("decidedAt", "decidedBy", "reasonCode");
        assertThat(asMap(schemaOf(document, "SequenceContinuityDetailResponse").get("properties")))
                .containsOnlyKeys("range", "gapIntervals", "gapIntervalsTruncated", "voidedNumbers");
        assertThat(asMap(schemaOf(document, "NumberIntervalResponse").get("properties"))).containsOnlyKeys("from", "to", "count");
    }

    @Test
    void theDtoSchemaIsTheClosedListOfEightRequiredMembers() {
        Map<String, Object> dto = schemaOf(parse(normalizedDocumentOf("admin")),
                "CurrentSessionResponse");

        Map<String, Object> properties = asMap(dto.get("properties"));
        assertThat(properties).containsOnlyKeys("sessionId", "accountId", "institutionId",
                "authenticationMethods", "accessTokenExpiresAt", "sessionExpiresAt",
                "idleExpiresAt", "permissions");
        assertThat(asList(dto.get("required"))).containsExactlyInAnyOrder("sessionId", "accountId",
                "institutionId", "authenticationMethods", "accessTokenExpiresAt",
                "sessionExpiresAt", "idleExpiresAt", "permissions");
        for (String instant : List.of("accessTokenExpiresAt", "sessionExpiresAt", "idleExpiresAt")) {
            assertThat(asMap(properties.get(instant))).containsEntry("format", "date-time");
        }
        assertThat(asMap(properties.get("authenticationMethods"))).containsEntry("type", "array");
    }

    @Test
    void theBearerSchemeIsDeclaredAsHttpBearerJwtInTheAdministrativeDocument() {
        Map<String, Object> components = asMap(parse(normalizedDocumentOf("admin"))
                .get("components"));

        assertThat(asMap(asMap(components.get("securitySchemes")).get("bearerAuth")))
                .containsEntry("type", "http").containsEntry("scheme", "bearer")
                .containsEntry("bearerFormat", "JWT");
    }

    /** BI25 and BI27: the login is one POST with exactly the seven approved responses. */
    @Test
    void theLoginIsOnePostWithExactlyTheSevenApprovedResponsesAndNoSecurityRequirement() {
        Map<String, Object> admin = parse(normalizedDocumentOf("admin"));
        Map<String, Object> path = asMap(asMap(admin.get("paths")).get(LOGIN_PATH));

        assertThat(path).as("the login and the closing of every session, and no other method")
                .containsOnlyKeys("post", "delete");
        Map<String, Object> operation = asMap(path.get("post"));
        assertThat(asMap(operation.get("responses")))
                .as("exactly the approved responses: no 500, nothing the translator adds")
                .containsOnlyKeys("200", "400", "401", "403", "415", "429", "503");
        assertThat(operation.get("security")).as("the login needs no credential").isNull();
        assertThat(operation.get("parameters")).as("no header and no parameter").isNull();
        Map<String, Object> body = asMap(asMap(asMap(operation.get("requestBody")).get("content"))
                .get("application/json"));
        assertThat(asMap(body.get("schema")))
                .containsEntry("$ref", "#/components/schemas/LoginRequest");
        assertThat(asMap(asMap(operation.get("requestBody")).get("content")))
                .containsOnlyKeys("application/json");
    }

    @Test
    void theLoginErrorsArePlainProblemDetailsAndTheSuccessIsAOneOfOnTheStatusDiscriminator() {
        Map<String, Object> admin = parse(normalizedDocumentOf("admin"));
        Map<String, Object> responses = asMap(asMap(asMap(asMap(admin.get("paths"))
                .get(LOGIN_PATH)).get("post")).get("responses"));

        for (String code : List.of("400", "401", "403", "415", "429", "503")) {
            Map<String, Object> content = asMap(asMap(responses.get(code)).get("content"));
            assertThat(content).as("the %s response", code)
                    .containsOnlyKeys("application/problem+json");
            assertThat(asMap(asMap(content.get("application/problem+json")).get("schema")))
                    .containsEntry("$ref", "#/components/schemas/ProblemDetail");
        }
        assertThat(asMap(asMap(responses.get("401")).get("headers"))).containsOnlyKeys("WWW-Authenticate");
        assertThat(asMap(asMap(responses.get("429")).get("headers"))).containsOnlyKeys("Retry-After");
        Map<String, Object> success = asMap(asMap(responses.get("200")).get("content"));
        assertThat(success).containsOnlyKeys("application/json");
        assertThat(asMap(asMap(success.get("application/json")).get("schema")))
                .containsEntry("$ref", "#/components/schemas/LoginResponse");
        Map<String, Object> login = schemaOf(admin, "LoginResponse");
        assertThat(asList(login.get("oneOf"))).extracting(item -> asMap(item).get("$ref"))
                .containsExactlyInAnyOrder("#/components/schemas/AuthenticatedSessionResponse",
                        "#/components/schemas/SecondFactorPendingResponse");
        assertThat(asMap(login.get("discriminator"))).containsEntry("propertyName", "status");
    }

    @Test
    void theLoginSchemasAreTheClosedListsOfMembersTheContractDeclares() {
        Map<String, Object> admin = parse(normalizedDocumentOf("admin"));

        assertThat(asMap(schemaOf(admin, "LoginRequest").get("properties")))
                .containsOnlyKeys("identifier", "password");
        assertThat(asList(schemaOf(admin, "LoginRequest").get("required")))
                .containsExactlyInAnyOrder("identifier", "password");
        assertThat(asMap(schemaOf(admin, "AuthenticatedSessionResponse").get("properties")))
                .containsOnlyKeys("status", "accessToken", "accessTokenExpiresAt",
                        "sessionExpiresAt", "idleExpiresAt");
        assertThat(asMap(schemaOf(admin, "SecondFactorPendingResponse").get("properties")))
                .containsOnlyKeys("status", "secondFactorToken", "secondFactorTokenExpiresAt");
        assertThat(asList(asMap(asMap(schemaOf(admin, "SecondFactorPendingResponse")
                .get("properties")).get("status")).get("enum")))
                .containsExactlyInAnyOrder("second-factor-required",
                        "second-factor-enrollment-required");
    }

    /** BI27. */
    @Test
    void thePortalDocumentStillHoldsNoOperation() {
        assertThat(pathsOf(parse(normalizedDocumentOf("portal")))).isEmpty();
    }

    /**
     * BI139, BI24 and BI59, extended by the academic structure, the student registry, the enrollments, the guardians and
     * the student import: forty-five operations (the eight of the session and the report, plus twelve of the structure,
     * four of the registry, six of the enrollments, eight of the guardians, two of them the consents of a guardian, and
     * seven of the imports), and exactly thirty-eight declare a permission: the report, the twelve of the structure, the
     * four of the registry, the six of the enrollments, the eight of the guardians and the nine of the imports.
     */
    @Test
    void theAdministrativeDocumentHoldsFiftyOperationsAndFortyThreeDeclareAPermission() {
        Map<String, Object> admin = parse(normalizedDocumentOf("admin"));
        List<String> withPermission = new ArrayList<>();
        int operations = 0;
        for (Map.Entry<String, Object> path : asMap(admin.get("paths")).entrySet()) {
            for (Map.Entry<String, Object> method : asMap(path.getValue()).entrySet()) {
                operations++;
                if (asMap(method.getValue()).containsKey("x-required-permission")) {
                    withPermission.add(method.getKey() + " " + path.getKey());
                }
            }
        }

        assertThat(operations).isEqualTo(182);
        List<String> expected = new ArrayList<>(List.of("get " + ROLES_PATH,
                "get /api/v1/catalog/payment-concepts", "post /api/v1/catalog/payment-concepts",
                "put /api/v1/catalog/payment-concepts/{id}", "get /api/v1/catalog/price-lists",
                "post /api/v1/catalog/price-lists", "get /api/v1/catalog/price-lists/{id}",
                "put /api/v1/catalog/price-lists/{id}", "post /api/v1/catalog/price-lists/{id}/items",
                "get /api/v1/catalog/tax-rates", "post /api/v1/catalog/tax-rates",
                "get /api/v1/catalog/tax-rates/{id}", "put /api/v1/catalog/tax-rates/{id}",
                "post /api/v1/catalog/tax-rates/{id}/periods", "get /api/v1/charges/plans",
                "post /api/v1/charges/plans", "get /api/v1/charges/plans/{id}", "put /api/v1/charges/plans/{id}",
                "post /api/v1/charges/plans/{id}/items", "delete /api/v1/charges/plans/{id}/items/{itemId}",
                "get /api/v1/charges/plans/{id}/accrual-periods", "post /api/v1/charges/plans/{id}/accrual-preview",
                "get /api/v1/charges/plans/{planId}/simulation",
                "post /api/v1/charges/plans/{id}/accrual-runs", "get /api/v1/charges/accrual-runs",
                "get /api/v1/charges/accrual-runs/{runId}", "get /api/v1/charges/students/{studentId}/statement",
                "get /api/v1/charges/students/{studentId}/charges", "post /api/v1/charges/{chargeId}/void",
                "post /api/v1/charges/manual-charge-requests", "get /api/v1/charges/manual-charge-requests",
                "get /api/v1/charges/manual-charge-requests/{id}", "post /api/v1/charges/manual-charge-requests/{id}/approve",
                "post /api/v1/charges/manual-charge-requests/{id}/reject",
                "post /api/v1/charges/adjustment-requests", "get /api/v1/charges/adjustment-requests",
                "get /api/v1/charges/adjustment-requests/{id}", "post /api/v1/charges/adjustment-requests/{id}/approve",
                "post /api/v1/charges/adjustment-requests/{id}/reject",
                "get /api/v1/charges/integrity-runs", "get /api/v1/charges/integrity-runs/latest",
                "get /api/v1/charges/integrity-runs/{runId}", "get /api/v1/charges/posting-accounts",
                "put /api/v1/charges/posting-accounts", "post /api/v1/cashbox/sessions", "get /api/v1/cashbox/sessions/current",
                "post /api/v1/cashbox/sessions/{sessionId}/movements", "post /api/v1/cashbox/sessions/{sessionId}/close",
                "post /api/v1/cashbox/sessions/{sessionId}/approve", "get /api/v1/cashbox/sessions",
                "get /api/v1/cashbox/sessions/{sessionId}", "post /api/v1/payments", "get /api/v1/payments", "get /api/v1/payments/posting-accounts",
                "put /api/v1/payments/posting-accounts", "get /api/v1/payments/{id}", "get /api/v1/payments/credit", "post /api/v1/payments/credit-applications", "get /api/v1/payments/credit-applications", "post /api/v1/payments/credit-transfers", "get /api/v1/payments/credit-transfers/siblings", "get /api/v1/payments/credit-transfers", "get /api/v1/payments/credit-transfers/{id}", "post /api/v1/payments/credit-transfers/{id}/approve", "post /api/v1/payments/credit-transfers/{id}/reject", "post /api/v1/payments/credit-refunds", "get /api/v1/payments/credit-refunds", "get /api/v1/payments/credit-refunds/{id}", "post /api/v1/payments/credit-refunds/{id}/approve", "post /api/v1/payments/credit-refunds/{id}/reject", "post /api/v1/payments/credit-refunds/{id}/cancel", "post /api/v1/payments/credit-refunds/{id}/deliver-cash", "post /api/v1/payments/credit-refunds/{id}/deliver-transfer", "post /api/v1/payments/{paymentId}/reversal-requests", "get /api/v1/payments/reversal-requests", "get /api/v1/payments/reversal-requests/{id}", "post /api/v1/payments/reversal-requests/{id}/approve", "post /api/v1/payments/reversal-requests/{id}/reject", "post /api/v1/payments/{id}/confirm",
                "post /api/v1/payments/{id}/reject",
                "get /api/v1/scholarships", "post /api/v1/scholarships", "get /api/v1/scholarships/{id}",
                "put /api/v1/scholarships/{id}", "post /api/v1/scholarships/{id}/deactivate",
                "post /api/v1/scholarships/{id}/reactivate", "get /api/v1/scholarship-awards",
                "post /api/v1/scholarship-awards", "get /api/v1/scholarship-awards/{id}",
                "post /api/v1/scholarship-awards/{id}/approve", "post /api/v1/scholarship-awards/{id}/reject",
                "post /api/v1/scholarship-awards/{id}/revoke", "get /api/v1/scholarships/discounts", "post /api/v1/scholarships/discounts",
                "get /api/v1/scholarships/discounts/{id}", "put /api/v1/scholarships/discounts/{id}",
                "post /api/v1/scholarships/discounts/{id}/deactivate", "post /api/v1/scholarships/discounts/{id}/reactivate",
                "post /api/v1/scholarships/discounts/{id}/approve", "post /api/v1/scholarships/discounts/{id}/reject",
                "get /api/v1/scholarships/discount-assignments", "post /api/v1/scholarships/discount-assignments",
                "get /api/v1/scholarships/discount-assignments/{id}", "post /api/v1/scholarships/discount-assignments/{id}/approve",
                "post /api/v1/scholarships/discount-assignments/{id}/reject", "post /api/v1/scholarships/discount-assignments/{id}/revoke",
                "get /api/v1/ledger/accounts", "post /api/v1/ledger/accounts",
                "put /api/v1/ledger/accounts/{id}",
                "get /api/v1/invoicing/cai-ranges", "post /api/v1/invoicing/cai-ranges",
                "get /api/v1/invoicing/cai-ranges/{id}", "post /api/v1/invoicing/cai-ranges/{id}/activation",
                "post /api/v1/invoicing/cai-ranges/{id}/suspension",
                "get /api/v1/invoicing/invoices", "post /api/v1/invoicing/invoices", "get /api/v1/invoicing/invoices/{id}",
                "post /api/v1/invoicing/invoices/{id}/credit-notes", "get /api/v1/invoicing/credit-notes/{id}",
                "post /api/v1/invoicing/invoices/{id}/void-requests", "get /api/v1/invoicing/void-requests",
                "get /api/v1/invoicing/void-requests/{id}", "post /api/v1/invoicing/void-requests/{id}/approval",
                "post /api/v1/invoicing/void-requests/{id}/rejection",
                "get /api/v1/invoicing/sequence-continuity", "get /api/v1/invoicing/sequence-continuity/{id}",
                "get /api/v1/collections/dunning-rules", "post /api/v1/collections/dunning-rules",
                "get /api/v1/collections/dunning-rules/{id}", "post /api/v1/collections/dunning-rules/{id}/activation",
                "post /api/v1/collections/dunning-rules/{id}/discard", "get /api/v1/collections/dunning-simulation"));
        for (String resource : List.of("academic-years", "modalities", "grades", "sections")) {
            String collection = "/api/v1/organization/" + resource;
            expected.addAll(List.of("get " + collection, "post " + collection,
                    "put " + collection + "/{id}"));
        }
        expected.addAll(List.of("get /api/v1/students", "post /api/v1/students", "get /api/v1/students/{id}",
                "put /api/v1/students/{id}"));
        expected.addAll(List.of("get /api/v1/enrollments", "post /api/v1/enrollments",
                "get /api/v1/enrollments/{id}", "post /api/v1/enrollments/{id}/transfer",
                "post /api/v1/enrollments/{id}/exit", "put /api/v1/enrollments/{id}/booklet-number", "get /api/v1/students/{studentId}/enrollments"));
        expected.addAll(List.of("get /api/v1/guardians", "post /api/v1/guardians", "get /api/v1/guardians/{id}",
                "put /api/v1/guardians/{id}", "get /api/v1/guardians/{id}/consents",
                "post /api/v1/guardians/{id}/consents", "get /api/v1/students/{studentId}/guardians",
                "put /api/v1/students/{studentId}/guardians"));
        expected.addAll(List.of("post /api/v1/imports/students/simulate", "post /api/v1/imports/students/apply",
                "post /api/v1/imports/guardians/simulate", "post /api/v1/imports/guardians/apply",
                "post /api/v1/imports/guardian-links/simulate", "post /api/v1/imports/guardian-links/apply",
                "post /api/v1/imports/enrollments/simulate", "post /api/v1/imports/enrollments/apply",
                "get /api/v1/imports", "post /api/v1/imports/reconciliations",
                "get /api/v1/imports/reconciliations/preview", "get /api/v1/imports/reconciliations"));
        assertThat(withPermission).containsExactlyInAnyOrderElementsOf(expected);
    }

    @Test
    void theRolesReportDeclaresTheBearerTheIdentityReadPermissionAndOnlyFourResponses() {
        Map<String, Object> admin = parse(normalizedDocumentOf("admin"));
        Map<String, Object> path = asMap(asMap(admin.get("paths")).get(ROLES_PATH));
        assertThat(path).as("a read, and no other method").containsOnlyKeys("get");
        Map<String, Object> operation = asMap(path.get("get"));

        assertThat(operation.get("operationId")).isEqualTo("listRolePermissions");
        assertThat(asList(operation.get("tags"))).containsExactly("identity-roles");
        assertThat(operation.get("x-required-permission")).isEqualTo("identity:read");
        assertThat(asMap(operation.get("responses"))).containsOnlyKeys("200", "401", "403", "500");
        assertThat(asList(operation.get("security"))).hasSize(1);
        assertThat(asMap(asList(operation.get("security")).get(0))).containsOnlyKeys("bearerAuth");
        assertThat(operation.get("parameters")).as("no parameter, no Idempotency-Key").isNull();
        assertThat(operation.get("requestBody")).as("a read has no body").isNull();
        for (String code : List.of("401", "403", "500")) {
            Map<String, Object> content = asMap(asMap(asMap(operation.get("responses")).get(code))
                    .get("content"));
            assertThat(asMap(asMap(content.get("application/problem+json")).get("schema")))
                    .containsEntry("$ref", "#/components/schemas/ProblemDetail");
        }
        assertThat(asMap(asMap(asMap(asMap(asMap(operation.get("responses")).get("200"))
                .get("content")).get("application/json")).get("schema")))
                .containsEntry("$ref", "#/components/schemas/RolesReportResponse");
    }

    @Test
    void theRolesReportSchemaIsTheClosedListOfRolesWithCodeAndPermissions() {
        Map<String, Object> admin = parse(normalizedDocumentOf("admin"));

        Map<String, Object> report = schemaOf(admin, "RolesReportResponse");
        assertThat(asMap(report.get("properties"))).containsOnlyKeys("roles");
        Map<String, Object> role = schemaOf(admin, "RolePermissions");
        assertThat(asMap(role.get("properties"))).containsOnlyKeys("code", "permissions");
    }

    /**
     * BI25, the negative control: the document of a route to which the translator added a response
     * nobody approved (a {@code 403} and a {@code 429} here) fails the comparison naming that
     * response, so a response that appears without a visible edit of the snapshot cannot pass.
     */
    @ParameterizedTest
    @ValueSource(strings = {"403", "429"})
    void anUnapprovedResponseOfTheTranslatorFailsNamingTheAddedResponse(String code,
            @TempDir Path temporary) throws IOException {
        assertAnAddedResponseFailsTheComparison(SESSION_PATH, code, temporary);
    }

    /** BI139: the same control over the report, whose approved responses are the four of its contract. */
    @ParameterizedTest
    @ValueSource(strings = {"404", "429", "default"})
    void anUnapprovedResponseOfTheRolesReportFailsNamingTheAddedResponse(String code,
            @TempDir Path temporary) throws IOException {
        assertAnAddedResponseFailsTheComparison(ROLES_PATH, code, temporary);
    }

    private static void assertAnAddedResponseFailsTheComparison(String route, String code,
            Path temporary) throws IOException {
        Map<String, Object> altered = parse(Files.readString(
                SNAPSHOT_DIRECTORY.resolve(fileNameOf("admin")), StandardCharsets.UTF_8));
        asMap(asMap(asMap(asMap(altered.get("paths")).get(route)).get("get"))
                .get("responses")).put(code, new TreeMap<String, Object>(
                        Map.of("description", "added by the translator")));
        String generated = JSON.writerWithDefaultPrettyPrinter()
                .writeValueAsString(sorted(altered)).replace("\r\n", "\n") + "\n";
        Path snapshotDirectory = Files.createDirectories(temporary.resolve("openapi"));
        Files.writeString(snapshotDirectory.resolve(fileNameOf("admin")),
                Files.readString(SNAPSHOT_DIRECTORY.resolve(fileNameOf("admin")),
                        StandardCharsets.UTF_8), StandardCharsets.UTF_8);

        assertThatThrownBy(() -> verifyAgainstSnapshot("admin", generated, snapshotDirectory,
                temporary.resolve("generated"), false))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("first at $.paths." + route + ".get.responses." + code);
    }

    private static String normalizedDocumentOf(String appProfile) {
        try (OpenApiProcess process = OpenApiProcess.start(appProfile, "local")) {
            HttpResponse<String> response = process.get(OpenApiProcess.API_DOCS_PATH);
            assertThat(response.statusCode()).isEqualTo(200);
            Map<String, Object> document = parse(response.body());
            document.remove("servers");
            return JSON.writerWithDefaultPrettyPrinter()
                    .writeValueAsString(sorted(document))
                    .replace("\r\n", "\n") + "\n";
        }
    }

    /** Recursively rebuilds every JSON object as a {@link TreeMap}, so keys come out sorted. */
    private static Object sorted(Object node) {
        if (node instanceof Map<?, ?> map) {
            Map<String, Object> result = new TreeMap<>();
            map.forEach((key, value) -> result.put(String.valueOf(key), sorted(value)));
            return result;
        }
        if (node instanceof List<?> list) {
            List<Object> result = new ArrayList<>(list.size());
            list.forEach(value -> result.add(sorted(value)));
            return result;
        }
        return node;
    }

    /** The JSON path of the first difference, never the documents themselves. */
    private static String firstDifference(Object approved, Object generated, String path) {
        if (approved instanceof Map<?, ?> left && generated instanceof Map<?, ?> right) {
            Set<Object> keys = new TreeSet<>(
                    (a, b) -> String.valueOf(a).compareTo(String.valueOf(b)));
            keys.addAll(left.keySet());
            keys.addAll(right.keySet());
            for (Object key : keys) {
                if (!left.containsKey(key) || !right.containsKey(key)) {
                    return path + "." + key;
                }
                String inner = firstDifference(left.get(key), right.get(key), path + "." + key);
                if (inner != null) {
                    return inner;
                }
            }
            return null;
        }
        if (approved instanceof List<?> left && generated instanceof List<?> right) {
            for (int i = 0; i < Math.max(left.size(), right.size()); i++) {
                if (i >= left.size() || i >= right.size()) {
                    return path + "[" + i + "]";
                }
                String inner = firstDifference(left.get(i), right.get(i), path + "[" + i + "]");
                if (inner != null) {
                    return inner;
                }
            }
            return null;
        }
        return Objects.equals(approved, generated) ? null : path;
    }

    private static Map<String, Object> schemaOf(Map<String, Object> document, String name) {
        Map<String, Object> schemas = asMap(asMap(document.get("components")).get("schemas"));
        assertThat(schemas).as("the %s schema must be published", name).containsKey(name);
        return asMap(schemas.get(name));
    }

    /** In OpenAPI 3.1 a schema's type may be written as a string or as a one-element array. */
    private static String typeOf(Map<String, Object> schema) {
        Object type = schema.get("type");
        if (type instanceof List<?> list && list.size() == 1) {
            return String.valueOf(list.get(0));
        }
        return String.valueOf(type);
    }

    private static String titleOf(Map<String, Object> document) {
        return String.valueOf(asMap(document.get("info")).get("title"));
    }

    private static Set<String> pathsOf(Map<String, Object> document) {
        Object paths = document.get("paths");
        return paths == null ? Set.of() : asMap(paths).keySet();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> parse(String json) {
        return JSON.readValue(json, Map.class);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object value) {
        assertThat(value).isInstanceOf(Map.class);
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asList(Object value) {
        assertThat(value).isInstanceOf(List.class);
        return (List<Object>) value;
    }

    private static String fileNameOf(String appProfile) {
        return appProfile + ".openapi.json";
    }
}
