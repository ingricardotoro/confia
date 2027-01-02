package com.confia.shared.web.authorization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.confia.kernel.Permission;
import com.confia.shared.security.AuthenticatedActor;
import com.confia.shared.security.AuthenticationMethod;
import com.confia.shared.web.authentication.ActorAuthentication;
import com.confia.shared.web.harness.RecordingAuthorizationMetrics;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

/**
 * The closed list of permissioned routes (rbac-permission-matrix-and-audit-integration design.md D6
 * and D16; scenario AZ29): in production it is exactly the one route that reports the roles, and a
 * list cannot be changed after it is built.
 */
class PermissionedEndpointsTest {

    private static final PermissionedEndpoint PAY = new PermissionedEndpoint(HttpMethod.POST,
            "/test/pay", Permission.PAYMENTS_CREATE);

    @Test
    void theProductionListIsTheReportOfTheRolesAndTheTwelveRoutesOfTheAcademicStructure() {
        List<PermissionedEndpoint> expected = new ArrayList<>();
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/identity/roles",
                Permission.IDENTITY_READ));
        for (String resource : List.of("academic-years", "modalities", "grades", "sections")) {
            String collection = "/api/v1/organization/" + resource;
            expected.add(new PermissionedEndpoint(HttpMethod.GET, collection,
                    Permission.ORGANIZATION_READ));
            expected.add(new PermissionedEndpoint(HttpMethod.POST, collection,
                    Permission.ORGANIZATION_CREATE));
            expected.add(new PermissionedEndpoint(HttpMethod.PUT, collection + "/{id}",
                    Permission.ORGANIZATION_UPDATE));
        }
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/catalog/payment-concepts",
                Permission.CATALOG_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/catalog/payment-concepts",
                Permission.CATALOG_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.PUT, "/api/v1/catalog/payment-concepts/{id}",
                Permission.CATALOG_UPDATE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/catalog/price-lists",
                Permission.CATALOG_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/catalog/price-lists",
                Permission.CATALOG_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/catalog/price-lists/{id}",
                Permission.CATALOG_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.PUT, "/api/v1/catalog/price-lists/{id}",
                Permission.CATALOG_UPDATE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/catalog/price-lists/{id}/items",
                Permission.CATALOG_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/catalog/tax-rates",
                Permission.CATALOG_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/catalog/tax-rates",
                Permission.CATALOG_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/catalog/tax-rates/{id}",
                Permission.CATALOG_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.PUT, "/api/v1/catalog/tax-rates/{id}",
                Permission.CATALOG_UPDATE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/catalog/tax-rates/{id}/periods",
                Permission.CATALOG_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/charges/plans", Permission.CHARGES_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/charges/plans", Permission.CHARGES_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/charges/plans/{id}",
                Permission.CHARGES_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.PUT, "/api/v1/charges/plans/{id}",
                Permission.CHARGES_UPDATE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/charges/plans/{id}/items",
                Permission.CHARGES_UPDATE));
        expected.add(new PermissionedEndpoint(HttpMethod.DELETE, "/api/v1/charges/plans/{id}/items/{itemId}",
                Permission.CHARGES_UPDATE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/charges/plans/{id}/accrual-periods",
                Permission.CHARGES_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/charges/plans/{planId}/simulation",
                Permission.CHARGES_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/charges/plans/{id}/accrual-preview",
                Permission.CHARGES_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/charges/plans/{id}/accrual-runs",
                Permission.CHARGES_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/charges/accrual-runs", Permission.CHARGES_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/charges/accrual-runs/{runId}",
                Permission.CHARGES_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/charges/students/{studentId}/statement",
                Permission.CHARGES_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/charges/students/{studentId}/charges",
                Permission.CHARGES_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/charges/{chargeId}/void",
                Permission.CHARGES_VOID));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/charges/manual-charge-requests",
                Permission.CHARGES_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/charges/manual-charge-requests",
                Permission.CHARGES_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/charges/manual-charge-requests/{id}",
                Permission.CHARGES_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/charges/manual-charge-requests/{id}/approve",
                Permission.CHARGES_APPROVE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/charges/manual-charge-requests/{id}/reject",
                Permission.CHARGES_APPROVE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/charges/adjustment-requests",
                Permission.CHARGES_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/charges/adjustment-requests",
                Permission.CHARGES_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/charges/adjustment-requests/{id}",
                Permission.CHARGES_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/charges/adjustment-requests/{id}/approve",
                Permission.LEDGER_APPROVE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/charges/adjustment-requests/{id}/reject",
                Permission.LEDGER_APPROVE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/charges/integrity-runs",
                Permission.CHARGES_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/charges/integrity-runs/latest",
                Permission.CHARGES_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/charges/integrity-runs/{runId}",
                Permission.CHARGES_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/charges/posting-accounts",
                Permission.CHARGES_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.PUT, "/api/v1/charges/posting-accounts",
                Permission.LEDGER_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/cashbox/sessions",
                Permission.CASHBOX_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/cashbox/sessions/current",
                Permission.CASHBOX_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/cashbox/sessions/{sessionId}/movements",
                Permission.CASHBOX_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/cashbox/sessions/{sessionId}/close",
                Permission.CASHBOX_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/cashbox/sessions/{sessionId}/approve",
                Permission.CASHBOX_APPROVE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/cashbox/sessions",
                Permission.CASHBOX_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/cashbox/sessions/{sessionId}",
                Permission.CASHBOX_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/payments", Permission.PAYMENTS_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/payments", Permission.PAYMENTS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/payments/posting-accounts",
                Permission.LEDGER_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.PUT, "/api/v1/payments/posting-accounts",
                Permission.LEDGER_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/payments/{paymentId}/reversal-requests",
                Permission.PAYMENTS_VOID));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/payments/reversal-requests",
                Permission.PAYMENTS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/payments/reversal-requests/{id}",
                Permission.PAYMENTS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/payments/reversal-requests/{id}/approve",
                Permission.PAYMENTS_APPROVE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/payments/reversal-requests/{id}/reject",
                Permission.PAYMENTS_APPROVE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/payments/credit", Permission.PAYMENTS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/payments/credit-applications",
                Permission.PAYMENTS_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/payments/credit-applications",
                Permission.PAYMENTS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/payments/credit-transfers/siblings",
                Permission.PAYMENTS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/payments/credit-transfers",
                Permission.PAYMENTS_VOID));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/payments/credit-transfers",
                Permission.PAYMENTS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/payments/credit-transfers/{id}",
                Permission.PAYMENTS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/payments/credit-transfers/{id}/approve",
                Permission.PAYMENTS_APPROVE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/payments/credit-transfers/{id}/reject",
                Permission.PAYMENTS_APPROVE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/payments/credit-refunds",
                Permission.PAYMENTS_VOID));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/payments/credit-refunds", Permission.PAYMENTS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/payments/credit-refunds/{id}",
                Permission.PAYMENTS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/payments/credit-refunds/{id}/approve",
                Permission.PAYMENTS_APPROVE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/payments/credit-refunds/{id}/reject",
                Permission.PAYMENTS_APPROVE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/payments/credit-refunds/{id}/cancel",
                Permission.PAYMENTS_APPROVE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/payments/credit-refunds/{id}/deliver-cash",
                Permission.CASHBOX_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/payments/credit-refunds/{id}/deliver-transfer",
                Permission.PAYMENTS_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/payments/{id}", Permission.PAYMENTS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/payments/{id}/confirm",
                Permission.PAYMENTS_APPROVE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/payments/{id}/reject",
                Permission.PAYMENTS_APPROVE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/scholarships",
                Permission.SCHOLARSHIPS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/scholarships",
                Permission.SCHOLARSHIPS_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/scholarships/{id}",
                Permission.SCHOLARSHIPS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.PUT, "/api/v1/scholarships/{id}",
                Permission.SCHOLARSHIPS_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/scholarships/{id}/deactivate",
                Permission.SCHOLARSHIPS_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/scholarships/{id}/reactivate",
                Permission.SCHOLARSHIPS_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/scholarship-awards",
                Permission.SCHOLARSHIPS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/scholarship-awards",
                Permission.SCHOLARSHIPS_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/scholarship-awards/{id}",
                Permission.SCHOLARSHIPS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/scholarship-awards/{id}/approve",
                Permission.SCHOLARSHIPS_APPROVE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/scholarship-awards/{id}/reject",
                Permission.SCHOLARSHIPS_APPROVE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/scholarship-awards/{id}/revoke",
                Permission.SCHOLARSHIPS_VOID));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/scholarships/discounts",
                Permission.SCHOLARSHIPS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/scholarships/discounts",
                Permission.SCHOLARSHIPS_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/scholarships/discounts/{id}",
                Permission.SCHOLARSHIPS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.PUT, "/api/v1/scholarships/discounts/{id}",
                Permission.SCHOLARSHIPS_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/scholarships/discounts/{id}/deactivate",
                Permission.SCHOLARSHIPS_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/scholarships/discounts/{id}/reactivate",
                Permission.SCHOLARSHIPS_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/scholarships/discounts/{id}/approve",
                Permission.SCHOLARSHIPS_APPROVE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/scholarships/discounts/{id}/reject",
                Permission.SCHOLARSHIPS_APPROVE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/scholarships/discount-assignments",
                Permission.SCHOLARSHIPS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/scholarships/discount-assignments",
                Permission.SCHOLARSHIPS_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/scholarships/discount-assignments/{id}",
                Permission.SCHOLARSHIPS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/scholarships/discount-assignments/{id}/approve",
                Permission.SCHOLARSHIPS_APPROVE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/scholarships/discount-assignments/{id}/reject",
                Permission.SCHOLARSHIPS_APPROVE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/scholarships/discount-assignments/{id}/revoke",
                Permission.SCHOLARSHIPS_VOID));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/ledger/accounts", Permission.LEDGER_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/ledger/accounts",
                Permission.LEDGER_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.PUT, "/api/v1/ledger/accounts/{id}",
                Permission.LEDGER_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/students", Permission.STUDENTS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/students/{id}", Permission.STUDENTS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/students", Permission.STUDENTS_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.PUT, "/api/v1/students/{id}", Permission.STUDENTS_UPDATE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/enrollments", Permission.STUDENTS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/enrollments/{id}", Permission.STUDENTS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/students/{studentId}/enrollments",
                Permission.STUDENTS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/enrollments", Permission.STUDENTS_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/enrollments/{id}/transfer",
                Permission.STUDENTS_UPDATE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/enrollments/{id}/exit",
                Permission.STUDENTS_UPDATE));
        expected.add(new PermissionedEndpoint(HttpMethod.PUT, "/api/v1/enrollments/{id}/booklet-number",
                Permission.STUDENTS_UPDATE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/guardians", Permission.GUARDIANS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/guardians/{id}", Permission.GUARDIANS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/guardians", Permission.GUARDIANS_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.PUT, "/api/v1/guardians/{id}", Permission.GUARDIANS_UPDATE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/guardians/{id}/consents",
                Permission.GUARDIANS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/guardians/{id}/consents",
                Permission.GUARDIANS_UPDATE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/students/{studentId}/guardians",
                Permission.GUARDIANS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.PUT, "/api/v1/students/{studentId}/guardians",
                Permission.GUARDIANS_UPDATE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/imports/students/simulate",
                Permission.STUDENTS_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/imports/students/apply",
                Permission.STUDENTS_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/imports/guardians/simulate",
                Permission.GUARDIANS_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/imports/guardians/apply",
                Permission.GUARDIANS_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/imports/guardian-links/simulate",
                Permission.GUARDIANS_CREATE, List.of(Permission.GUARDIANS_UPDATE)));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/imports/guardian-links/apply",
                Permission.GUARDIANS_CREATE, List.of(Permission.GUARDIANS_UPDATE)));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/imports/enrollments/simulate",
                Permission.STUDENTS_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/imports/enrollments/apply",
                Permission.STUDENTS_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/imports", Permission.STUDENTS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/imports/reconciliations",
                Permission.STUDENTS_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/imports/reconciliations/preview",
                Permission.STUDENTS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/imports/reconciliations",
                Permission.STUDENTS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/invoicing/cai-ranges",
                Permission.INVOICING_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/invoicing/cai-ranges",
                Permission.INVOICING_CONFIGURE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/invoicing/cai-ranges/{id}",
                Permission.INVOICING_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/invoicing/cai-ranges/{id}/activation",
                Permission.INVOICING_APPROVE_CONFIGURATION));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/invoicing/cai-ranges/{id}/suspension",
                Permission.INVOICING_APPROVE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/invoicing/invoices",
                Permission.INVOICING_CREATE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/invoicing/invoices",
                Permission.INVOICING_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/invoicing/invoices/{id}",
                Permission.INVOICING_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/invoicing/invoices/{id}/credit-notes",
                Permission.INVOICING_VOID));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/invoicing/credit-notes/{id}",
                Permission.INVOICING_READ));
        expected.add(PermissionedEndpoint.anyOf(HttpMethod.POST, "/api/v1/invoicing/invoices/{id}/void-requests",
                Permission.INVOICING_REQUEST_VOID, Permission.INVOICING_VOID));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/invoicing/void-requests",
                Permission.INVOICING_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/invoicing/void-requests/{id}",
                Permission.INVOICING_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/invoicing/void-requests/{id}/approval",
                Permission.INVOICING_VOID));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/invoicing/void-requests/{id}/rejection",
                Permission.INVOICING_VOID));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/invoicing/sequence-continuity",
                Permission.REPORTING_READ, List.of(Permission.INVOICING_EXPORT)));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/invoicing/sequence-continuity/{id}",
                Permission.REPORTING_READ, List.of(Permission.INVOICING_EXPORT)));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/collections/dunning-rules",
                Permission.COLLECTIONS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/collections/dunning-rules",
                Permission.COLLECTIONS_CONFIGURE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/collections/dunning-rules/{id}",
                Permission.COLLECTIONS_READ));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/collections/dunning-rules/{id}/activation",
                Permission.COLLECTIONS_APPROVE));
        expected.add(new PermissionedEndpoint(HttpMethod.POST, "/api/v1/collections/dunning-rules/{id}/discard",
                Permission.COLLECTIONS_CONFIGURE));
        expected.add(new PermissionedEndpoint(HttpMethod.GET, "/api/v1/collections/dunning-simulation",
                Permission.COLLECTIONS_READ));

        assertThat(PermissionedEndpoints.forAdmin().endpoints()).containsExactlyElementsOf(expected);
    }

    /**
     * The continuity report needs reporting:read AND invoicing:export: either one alone is denied and names the one it lacks, and
     * invoicing:read (which the cashier holds) does not stand in for invoicing:export.
     */
    @Test
    void theContinuityRoutesGrantOnlyWhoHoldsBothReportingReadAndInvoicingExport() {
        AuthenticatedActor actor = new AuthenticatedActor(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                UUID.randomUUID(), Set.of(AuthenticationMethod.PASSWORD, AuthenticationMethod.ONE_TIME_PASSWORD), Instant.now(),
                Instant.now().plusSeconds(600));
        RecordingAuthorizationMetrics metrics = new RecordingAuthorizationMetrics();
        int checked = 0;
        for (PermissionedEndpoint endpoint : PermissionedEndpoints.forAdmin().endpoints()) {
            if (!endpoint.pattern().startsWith("/api/v1/invoicing/sequence-continuity")) {
                continue;
            }
            checked++;
            RequestAuthorizationContext context = new RequestAuthorizationContext(
                    new MockHttpServletRequest("GET", endpoint.pattern().replace("{id}", UUID.randomUUID().toString())));
            assertThat(endpoint.method()).isEqualTo(HttpMethod.GET);
            assertThat(new PermissionDecider(who -> Set.of(Permission.REPORTING_READ, Permission.INVOICING_EXPORT), metrics)
                    .forEndpoint(endpoint).authorize(() -> new ActorAuthentication(actor), context).isGranted()).isTrue();
            assertThatThrownBy(() -> new PermissionDecider(who -> Set.of(Permission.INVOICING_EXPORT), metrics)
                    .forEndpoint(endpoint).authorize(() -> new ActorAuthentication(actor), context))
                    .isInstanceOfSatisfying(PermissionDeniedException.class,
                            denied -> assertThat(denied.permission()).isEqualTo(Permission.REPORTING_READ));
            assertThatThrownBy(() -> new PermissionDecider(who -> Set.of(Permission.REPORTING_READ, Permission.INVOICING_READ), metrics)
                    .forEndpoint(endpoint).authorize(() -> new ActorAuthentication(actor), context))
                    .isInstanceOfSatisfying(PermissionDeniedException.class,
                            denied -> assertThat(denied.permission()).isEqualTo(Permission.INVOICING_EXPORT));
        }
        assertThat(checked).as("the list and the detail").isEqualTo(2);
    }

    @Test
    void aListHoldsExactlyTheRoutesItWasGiven() {
        assertThat(new PermissionedEndpoints(List.of(PAY)).endpoints()).containsExactly(PAY);
    }

    @Test
    void theListIsImmutableAndDetachedFromTheOneItWasBuiltFrom() {
        List<PermissionedEndpoint> source = new ArrayList<>(List.of(PAY));
        PermissionedEndpoints endpoints = new PermissionedEndpoints(source);
        source.clear();

        assertThat(endpoints.endpoints()).containsExactly(PAY);
        assertThatThrownBy(() -> endpoints.endpoints().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void anEntryRejectsAnyMissingMember() {
        assertThatThrownBy(() -> new PermissionedEndpoint(null, "/x", Permission.IDENTITY_READ))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new PermissionedEndpoint(HttpMethod.GET, null, Permission.IDENTITY_READ))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new PermissionedEndpoint(HttpMethod.GET, "/x", null))
                .isInstanceOf(NullPointerException.class);
    }
}
