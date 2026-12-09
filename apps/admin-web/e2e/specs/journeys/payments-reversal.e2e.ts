import AxeBuilder from "@axe-core/playwright";
import type { Page } from "@playwright/test";
import { A11Y_TAGS, partitionViolations } from "@confia/config/a11y";
import { paymentId } from "../../mock-api/payments-model.ts";
import { applyPreset, dialog, test } from "../../support/charges.ts";
import { clickNavigationLink } from "../../support/navigation.ts";
import { expect, recordedCalls, seedSession } from "../../support/scenario.ts";

// The reversal of a payment with approval by another person, from the detail of a confirmed payment to what the ledger, the statement and the cashbox
// show: the request with its reason and the written consequence, the refusal of what does not hold with nothing sent, the pending request that changes
// nothing, the requester who is not offered the decision, and the request of another account approved from the inbox by typing REVERSAR: the payment is
// then «Reversado» and struck through, the statement has the reversal line, and the expected cash of the cashbox drops L 1,500.00. With the cashbox no longer
// open the reversal of a cash payment is refused. Against the SIMULATED API, in the scenario of the acceptance criterion: the person registered L 1,500.00 in
// cash over two charges of student 1 and the inbox holds a request that another account made (the session of the simulator is one fixed account, so
// "another administrator" is that request). The self-approval refusal of the server (403) is proven by the model tests and the component tests, since the
// interface does not offer the action to the requester.
const COVERED = paymentId(4);
const CASH_OF_ANOTHER_STUDENT = paymentId(3);
const POST_REQUEST = (call: { method: string; path: string }) => call.method === "POST" && call.path.endsWith("/reversal-requests");
const POST_APPROVE = (call: { method: string; path: string }) => call.method === "POST" && call.path.endsWith("/approve");
const REASON = "El cobro se registró dos veces por un error de captura en la caja";
const SAVE = { timeout: 15_000 } as const;

// The pages are checked with no dialog open: the dialog of the typed word is checked in the component library, with its stories in both themes, and axe cannot
// tell the contrast of a text that sits over the overlay of a dialog.
async function expectNoBlockingViolations(page: Page): Promise<void> {
  const outcome = await new AxeBuilder({ page }).withTags([...A11Y_TAGS]).analyze();
  expect(partitionViolations(outcome.violations, outcome.incomplete).blocking.map((violation) => violation.id)).toEqual([]);
}

test.describe("a payment reversal with approval by another person", () => {
  test("requests a reversal and sees nothing change, is not offered to approve it, and approves the request of another person by typing REVERSAR: the payment is reversed, the statement has the reversal and the expected cash drops L 1,500.00", async ({
    page,
    request,
    scenarioId,
  }) => {
    await applyPreset(page, scenarioId, "payments-reversal");
    await seedSession(page);

    // The expected cash of the open cashbox before: 500.00 of float, plus the deposit and the withdrawal of the seed, plus the L 1,500.00 of the payment.
    await clickNavigationLink(page, "Mi caja");
    await expect(page.getByText("2,050.00").first()).toBeVisible(SAVE);

    // A confirmed cash payment of another student: the request with the written consequence, and a reason that does not hold is refused with nothing sent.
    await page.goto(`/payments/${CASH_OF_ANOTHER_STUDENT}`);
    await expect(page.getByRole("heading", { level: 2, name: /Pago del/ })).toBeVisible(SAVE);
    await expectNoBlockingViolations(page);
    await page.getByRole("button", { name: "Solicitar reverso" }).click();
    await expect(dialog(page).getByText(/vuelven a quedar abiertos/)).toBeVisible();
    await expect(dialog(page).getByText(/el efectivo esperado de la caja en que se cobró baja en ese mismo importe/)).toBeVisible();
    await dialog(page).getByLabel(/^Motivo del reverso/).fill("muy corto");
    await dialog(page).getByRole("button", { name: "Solicitar reverso" }).click();
    await expect(dialog(page).getByText(/Hay 1 campo con error/)).toBeVisible();
    expect((await recordedCalls(request, scenarioId)).filter(POST_REQUEST)).toHaveLength(0);

    await dialog(page).getByLabel(/^Motivo del reverso/).fill(REASON);
    await dialog(page).getByRole("button", { name: "Solicitar reverso" }).click();

    // The pending request: nothing changed, the payment is still confirmed and the request is shown in force.
    await expect(page.getByText(/La solicitud de reverso quedó registrada y pendiente/)).toBeVisible(SAVE);
    expect((await recordedCalls(request, scenarioId)).filter(POST_REQUEST)).toHaveLength(1);
    await expect(page.getByText("Confirmado").first()).toBeVisible();
    await expect(page.getByRole("button", { name: "Solicitar reverso" })).toHaveCount(0);
    await expectNoBlockingViolations(page);

    // The same account is not offered the decision on its own request.
    await page.getByRole("button", { name: "Ver la solicitud de reverso" }).click();
    await expect(page.getByText(/Usted hizo esta solicitud/)).toBeVisible();
    await expect(page.getByRole("button", { name: "Aprobar" })).toHaveCount(0);
    await expect(page.getByRole("button", { name: "Rechazar" })).toHaveCount(0);
    await expectNoBlockingViolations(page);

    // The inbox holds both requests; the one of another account offers the decision.
    await clickNavigationLink(page, "Reversos de pago");
    await expect(page.getByRole("heading", { level: 2, name: "Reversos de pago" })).toBeVisible();
    const inbox = page.getByRole("table", { name: "Solicitudes de reverso de pago" }).getByRole("row");
    await expect(inbox).toHaveCount(3);
    await expectNoBlockingViolations(page);
    await page.getByRole("combobox", { name: "Estado" }).selectOption({ label: "Pendiente de aprobación" });
    await expect(page).toHaveURL(/status=PENDING/);
    await expect(inbox).toHaveCount(3);
    await inbox.filter({ hasText: "1,500.00 lempiras hondureños" }).getByRole("link").click();
    await expect(page.getByRole("button", { name: "Aprobar" })).toBeVisible();

    // Approving asks for the word: the button stays disabled until it is typed exactly.
    await page.getByRole("button", { name: "Aprobar" }).click();
    await expect(dialog(page).getByText(REASON)).toBeVisible();
    await expect(dialog(page).getByText(/volverán a quedar abiertos y su saldo aumentará/)).toBeVisible();
    const confirm = dialog(page).getByRole("button", { name: "Reversar el pago" });
    await expect(dialog(page).getByRole("button", { name: "Cancelar" })).toBeFocused();
    await expect(confirm).toBeDisabled();
    await dialog(page).getByLabel(/Para confirmar, escribir REVERSAR/).fill("reversar");
    await expect(confirm).toBeDisabled();
    await dialog(page).getByLabel(/Para confirmar, escribir REVERSAR/).fill("REVERSAR");
    await expect(confirm).toBeEnabled();
    expect((await recordedCalls(request, scenarioId)).filter(POST_APPROVE)).toHaveLength(0);
    await confirm.click();

    await expect(page.getByText(/El pago quedó reversado/)).toBeVisible(SAVE);
    await expect(page.getByRole("button", { name: "Aprobar" })).toHaveCount(0);
    expect((await recordedCalls(request, scenarioId)).filter(POST_APPROVE)).toHaveLength(1);
    await expectNoBlockingViolations(page);

    // The payment is Reversado and struck through, never hidden, with its allocations.
    await page.getByRole("button", { name: "Ver el pago" }).click();
    await expect(page).toHaveURL(new RegExp(`/payments/${COVERED}$`));
    await expect(page.getByText("Reversado").first()).toBeVisible(SAVE);
    await expect(page.locator(".line-through").first()).toContainText("1,500.00");
    await expect(page.getByText(/Este pago fue reversado/)).toBeVisible();
    await expect(page.getByRole("table", { name: /Cargos a los que se aplicó el pago/ })).toBeVisible();
    await expectNoBlockingViolations(page);

    // The statement shows the payment and its reversal.
    await page.getByRole("button", { name: "Ver el estado de cuenta" }).first().click();
    await expect(page).toHaveURL(/\/charges\/statement\?studentId=/);
    await expect(page.getByRole("row").filter({ hasText: "Reverso de pago" })).toHaveCount(1, SAVE);
    await expect(page.getByRole("row").filter({ hasText: "Reverso de pago" })).toContainText("1,500.00");

    // The expected cash dropped L 1,500.00.
    await clickNavigationLink(page, "Mi caja");
    await expect(page.getByText("550.00").first()).toBeVisible(SAVE);
    await expect(page.getByRole("table", { name: "Movimientos de la caja" }).getByRole("row").filter({ hasText: "Salida por reverso de pago" })).toHaveCount(1);

    // The list of payments keeps it, struck through, and the status can be chosen.
    await clickNavigationLink(page, "Pagos");
    const payments = page.getByRole("table", { name: "Pagos registrados" }).getByRole("row");
    await expect(payments.filter({ hasText: "Reversado" })).toHaveCount(1, SAVE);
    await expect(payments.filter({ hasText: "Reversado" }).locator(".line-through").filter({ hasText: "1,500.00" }).first()).toBeVisible();
    await expectNoBlockingViolations(page);
  });

  test("refuses the reversal of a cash payment when its cashbox is no longer open, and tells the person that the money comes back by refund", async ({ page, request, scenarioId }) => {
    await applyPreset(page, scenarioId, "payments-reversal-session-closed");
    await seedSession(page);
    await page.goto(`/payments/${CASH_OF_ANOTHER_STUDENT}`);
    await page.getByRole("button", { name: "Solicitar reverso" }).click();
    await dialog(page).getByLabel(/^Motivo del reverso/).fill(REASON);
    await dialog(page).getByRole("button", { name: "Solicitar reverso" }).click();

    await expect(dialog(page).getByText(/ya no está abierta, así que el efectivo no se puede reversar aquí/)).toBeVisible(SAVE);
    await expect(dialog(page).getByText(/Ese dinero vuelve por reembolso/)).toBeVisible();
    expect((await recordedCalls(request, scenarioId)).filter(POST_REQUEST)).toHaveLength(1);

    // The same refusal on approving, with the word kept in the dialog.
    await page.goto(`/payments/reversals`);
    await page.getByRole("table", { name: "Solicitudes de reverso de pago" }).getByRole("row").filter({ hasText: "1,500.00 lempiras hondureños" }).getByRole("link").click();
    await page.getByRole("button", { name: "Aprobar" }).click();
    await dialog(page).getByLabel(/Para confirmar, escribir REVERSAR/).fill("REVERSAR");
    await dialog(page).getByRole("button", { name: "Reversar el pago" }).click();
    await expect(dialog(page).getByText(/ya no está abierta, así que el efectivo no se puede reversar aquí/)).toBeVisible(SAVE);
    await expect(dialog(page).getByLabel(/Para confirmar, escribir REVERSAR/)).toHaveValue("REVERSAR");
  });

  test("rejects a request with its reason, and the payment stays confirmed", async ({ page, scenarioId }) => {
    await applyPreset(page, scenarioId, "payments-reversal");
    await seedSession(page);
    await page.goto("/payments/reversals");
    await page.getByRole("table", { name: "Solicitudes de reverso de pago" }).getByRole("row").filter({ hasText: "1,500.00 lempiras hondureños" }).getByRole("link").click();
    await page.getByRole("button", { name: "Rechazar" }).click();
    await dialog(page).getByRole("button", { name: "Rechazar reverso" }).click();
    await expect(dialog(page).getByText(/Hay 1 campo con error/)).toBeVisible();
    await dialog(page).getByLabel(/^Motivo del rechazo/).fill("El cobro estaba bien y no corresponde reversarlo");
    await dialog(page).getByRole("button", { name: "Rechazar reverso" }).click();

    await expect(page.getByText(/La solicitud de reverso quedó rechazada/)).toBeVisible(SAVE);
    await page.getByRole("button", { name: "Ver el pago" }).click();
    await expect(page.getByText("Confirmado").first()).toBeVisible(SAVE);
    await expect(page.getByRole("button", { name: "Solicitar reverso" })).toBeVisible();
  });

  test("tells the person that there are no requests when the inbox is empty", async ({ page }) => {
    await seedSession(page);
    await page.goto("/payments/reversals");

    await expect(page.getByText("Todavía no hay solicitudes de reverso")).toBeVisible(SAVE);
    await expectNoBlockingViolations(page);
  });

  test("tells the person that the requests could not be loaded, and loads them when they retry", async ({ page, scenarioId }) => {
    await applyPreset(page, scenarioId, "payments-server-error");
    await seedSession(page);
    await page.goto("/payments/reversals");
    await expect(page.getByText("No se pudieron cargar las solicitudes de reverso")).toBeVisible({ timeout: 30_000 });
    await expectNoBlockingViolations(page);

    await page.getByRole("button", { name: "Reintentar" }).click();

    await expect(page.getByText("Todavía no hay solicitudes de reverso")).toBeVisible(SAVE);
  });
});
