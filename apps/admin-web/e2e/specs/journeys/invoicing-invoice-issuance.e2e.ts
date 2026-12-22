import AxeBuilder from "@axe-core/playwright";
import type { Page } from "@playwright/test";
import { A11Y_TAGS, partitionViolations } from "@confia/config/a11y";
import { paymentId } from "../../mock-api/payments-model.ts";
import { applyPreset, dialog, test } from "../../support/charges.ts";
import { expect, recordedCalls, seedSession } from "../../support/scenario.ts";

// The invoice of a confirmed payment, from its detail to the invoice and back: the explicit confirmation that says the fiscal document cannot be undone, the one request
// with the number taken from the active range (701, after the 700 the range had assigned), the invoice with its lines, issuer, receiver (never an RTN), totals and the
// content hash, the notice of an invoice just issued that a reload does not repeat, the provisional format said in words, the payment that then offers «Ver factura» and
// refuses its reversal, and the consumption of the range that moved. And what stands in the way: no active range, a range with no number left, an invoice that does not
// exist, and a session that may read but not issue. Against the SIMULATED API, which repeats only the rules these journeys need: the real rules are the backend's.
const PAYMENT = paymentId(4);
const INVOICED_PAYMENT = paymentId(3);
const SEEDED_INVOICE = "00000000-0000-4000-8000-0000000e0001";
const ACTIVE_RANGE = "00000000-0000-4000-8000-0000000b0002";
const NUMBER = "001-002-01-00000701";
const SAVE = { timeout: 15_000 } as const;
const POST_ISSUE = (call: { method: string; path: string }) => call.method === "POST" && call.path === "/api/v1/invoicing/invoices";

async function expectNoBlockingViolations(page: Page): Promise<void> {
  const outcome = await new AxeBuilder({ page }).withTags([...A11Y_TAGS]).analyze();
  expect(partitionViolations(outcome.violations, outcome.incomplete).blocking.map((violation) => violation.id)).toEqual([]);
}

test.describe("the invoice of a confirmed payment", () => {
  test("issues the invoice from the payment after an explicit confirmation, lands on it with its notice, and the payment then offers Ver factura and refuses to be reversed", async ({
    page,
    request,
    scenarioId,
  }) => {
    await applyPreset(page, scenarioId, "invoicing-issue");
    await seedSession(page);
    await page.goto(`/payments/${PAYMENT}`);
    await expect(page.getByRole("heading", { level: 2, name: /Pago del/ })).toBeVisible(SAVE);

    // The confirmation restates the payment and the only emission point, and says that the fiscal document cannot be undone. Nothing is sent by opening it.
    await page.getByRole("button", { name: "Emitir factura" }).click();
    await expect(dialog(page).getByText(/no se puede editar, borrar ni reemplazar/)).toBeVisible();
    await expect(dialog(page).getByText(/Establecimiento 001, punto de emisión 002 \(CAI G7H8J9-K1L2M3\)/)).toBeVisible();
    await expect(dialog(page).getByText(/son provisionales hasta que el contador los valide/)).toBeVisible();
    expect((await recordedCalls(request, scenarioId)).filter(POST_ISSUE)).toHaveLength(0);
    await dialog(page).getByRole("button", { name: "Emitir factura" }).click();

    // The invoice, with the notice of an invoice just issued and the format said to be provisional.
    await expect(page).toHaveURL(new RegExp(`/invoicing/invoices/[0-9a-f-]{36}$`), SAVE);
    await expect(page.getByRole("heading", { level: 2, name: NUMBER })).toBeVisible(SAVE);
    await expect(page.getByText(`Se emitió la factura ${NUMBER}.`)).toBeVisible();
    await expect(page.getByText("Formato fiscal provisional")).toBeVisible();
    expect((await recordedCalls(request, scenarioId)).filter(POST_ISSUE)).toHaveLength(1);

    // Its data as the server holds it: lines (exempt in the simulator), totals, the receiver without any RTN, the issuer, the CAI and the hash.
    const lines = page.getByRole("table", { name: "Líneas de la factura" });
    await expect(lines.getByRole("row")).toHaveCount(3);
    await expect(lines.getByText("Exento").first()).toBeVisible();
    await expect(page.getByLabel("Totales de la factura").getByText("1,500.00").first()).toBeVisible();
    await expect(page.getByLabel("Datos del receptor").getByText("Sin RTN")).toBeVisible();
    await expect(page.getByLabel("Datos del emisor").getByText("Colegio Ejemplo")).toBeVisible();
    await expect(page.getByLabel("Datos de la factura").getByText("G7H8J9-K1L2M3")).toBeVisible();
    await expect(page.getByLabel("Datos de la factura").getByText(/^[0-9a-f]{64}$/)).toBeVisible();
    await expectNoBlockingViolations(page);

    // A reload does not repeat the announcement, and the invoice is the same.
    await page.reload();
    await expect(page.getByRole("heading", { level: 2, name: NUMBER })).toBeVisible(SAVE);
    await expect(page.getByText(`Se emitió la factura ${NUMBER}.`)).toHaveCount(0);

    // The payment it came from offers Ver factura, no longer Emitir factura, and refuses its reversal with the reason.
    await page.getByRole("button", { name: "Ver el pago de origen" }).click();
    await expect(page).toHaveURL(new RegExp(`/payments/${PAYMENT}$`));
    await expect(page.getByRole("button", { name: `Ver la factura ${NUMBER}` })).toBeVisible(SAVE);
    await expect(page.getByRole("button", { name: "Emitir factura" })).toHaveCount(0);
    await expectNoBlockingViolations(page);
    await page.getByRole("button", { name: "Solicitar reverso" }).click();
    await dialog(page).getByLabel(/^Motivo del reverso/).fill("El cobro se registró dos veces por un error de captura en la caja");
    await dialog(page).getByRole("button", { name: "Solicitar reverso" }).click();
    await expect(dialog(page).getByText(/Este pago ya tiene una factura emitida, así que no se puede reversar/)).toBeVisible(SAVE);
    await dialog(page).getByRole("button", { name: "Cancelar" }).click();

    // The consumption of the range moved with the number it gave.
    await page.goto(`/invoicing/cai-ranges/${ACTIVE_RANGE}`);
    await expect(page.getByLabel("Datos del rango").getByText("701", { exact: true })).toBeVisible(SAVE);
  });

  test("opens the seeded invoice by its address with taxed and exempt lines and the RTN of the receiver only said to exist, and its payment offers Ver factura and refuses its reversal", async ({
    page,
    scenarioId,
  }) => {
    await applyPreset(page, scenarioId, "invoicing-issued");
    await seedSession(page);
    await page.goto(`/invoicing/invoices/${SEEDED_INVOICE}`);

    await expect(page.getByRole("heading", { level: 2, name: "001-002-01-00000700" })).toBeVisible(SAVE);
    await expect(page.getByText(/Se emitió la factura/)).toHaveCount(0);
    const lines = page.getByRole("table", { name: "Líneas de la factura" });
    await expect(lines.getByText("15.0000 %")).toBeVisible();
    await expect(lines.getByText("Exento")).toBeVisible();
    await expect(page.getByLabel("Datos del receptor").getByText("Registrado en la factura (no se muestra aquí)")).toBeVisible();
    await expect(page.getByLabel("Totales de la factura").getByText("800.00").first()).toBeVisible();
    await expectNoBlockingViolations(page);

    await page.goto(`/payments/${INVOICED_PAYMENT}`);
    await expect(page.getByRole("button", { name: "Ver la factura 001-002-01-00000700" })).toBeVisible(SAVE);
    await page.getByRole("button", { name: "Ver la factura 001-002-01-00000700" }).click();
    await expect(page).toHaveURL(new RegExp(`/invoicing/invoices/${SEEDED_INVOICE}$`));
  });
});

test.describe("what stands in the way of an invoice", () => {
  test("says that there is no active range of invoices and offers no action", async ({ page, scenarioId }) => {
    await applyPreset(page, scenarioId, "invoicing-issue-no-range");
    await seedSession(page);
    await page.goto(`/payments/${PAYMENT}`);

    await expect(page.getByText("No hay un rango CAI activo para facturas")).toBeVisible(SAVE);
    await expect(page.getByRole("button", { name: "Emitir factura" })).toHaveCount(0);
    await expectNoBlockingViolations(page);
  });

  test("tells in the dialog that the range has no number left, keeps the dialog open and creates no invoice", async ({ page, request, scenarioId }) => {
    await applyPreset(page, scenarioId, "invoicing-issue-exhausted");
    await seedSession(page);
    await page.goto(`/payments/${PAYMENT}`);
    await page.getByRole("button", { name: "Emitir factura" }).click();
    await dialog(page).getByRole("button", { name: "Emitir factura" }).click();

    await expect(dialog(page).getByText(/ya no tiene números disponibles/)).toBeVisible(SAVE);
    await expect(dialog(page)).toBeVisible();
    await expect(page).toHaveURL(new RegExp(`/payments/${PAYMENT}$`));
    expect((await recordedCalls(request, scenarioId)).filter(POST_ISSUE)).toHaveLength(1);
  });

  test("tells that an invoice does not exist, with the way back and no retry", async ({ page, scenarioId }) => {
    await applyPreset(page, scenarioId, "invoicing-issued");
    await seedSession(page);
    await page.goto("/invoicing/invoices/00000000-0000-4000-8000-0000000e0999");

    await expect(page.getByText("No encontramos esta factura")).toBeVisible(SAVE);
    await expect(page.getByRole("link", { name: "Volver a los pagos" })).toBeVisible();
    await expect(page.getByRole("button", { name: "Reintentar" })).toHaveCount(0);
    await expectNoBlockingViolations(page);
  });

  test("offers no issuance to a session that holds only the reads, and no note about a missing range", async ({ page, scenarioId }) => {
    await applyPreset(page, scenarioId, "role-auditor");
    await seedSession(page);
    await page.goto(`/payments/${INVOICED_PAYMENT}`);

    await expect(page.getByRole("heading", { level: 2, name: /Pago del/ })).toBeVisible(SAVE);
    await expect(page.getByRole("button", { name: "Emitir factura" })).toHaveCount(0);
    await expect(page.getByText("No hay un rango CAI activo para facturas")).toHaveCount(0);
  });
});
