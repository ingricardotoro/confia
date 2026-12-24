import AxeBuilder from "@axe-core/playwright";
import type { Page } from "@playwright/test";
import { A11Y_TAGS, partitionViolations } from "@confia/config/a11y";
import { applyPreset, dialog, test } from "../../support/charges.ts";
import { expect, recordedCalls, seedSession } from "../../support/scenario.ts";

// The credit note of an invoice, from its detail to the note and back: the action only where it applies, the first step with what is left to credit of each line, the
// refusal of an amount above it, the explicit second step, the one request with its Idempotency-Key, the note with its lines, totals and notice (a reload does not repeat it),
// and the invoice that then lists the note and shows what is left of each line. And what stands in the way: the account that issued the invoice, and no range of credit notes.
// Against the SIMULATED API, which repeats only the rules these journeys need: the real rules are the backend's.
const INVOICE = "/invoicing/invoices/00000000-0000-4000-8000-0000000e0001";
const NUMBER = "001-002-03-00000001";
const SAVE = { timeout: 15_000 } as const;
const POST_NOTE = (call: { method: string; path: string }) => call.method === "POST" && call.path.endsWith("/credit-notes");

async function expectNoBlockingViolations(page: Page): Promise<void> {
  const outcome = await new AxeBuilder({ page }).withTags([...A11Y_TAGS]).analyze();
  expect(partitionViolations(outcome.violations, outcome.incomplete).blocking.map((violation) => violation.id)).toEqual([]);
}

/** Opens the invoice, the form, takes all that is left of the first line, chooses the reason and goes to the confirmation. */
async function toConfirmation(page: Page, scenarioId: string, preset: string): Promise<void> {
  await applyPreset(page, scenarioId, preset);
  await seedSession(page);
  await page.goto(INVOICE);
  await expect(page.getByRole("heading", { level: 2, name: "001-002-01-00000700" })).toBeVisible(SAVE);
  await page.getByRole("button", { name: "Emitir nota de crédito" }).click();
  await dialog(page).getByRole("button", { name: "Acreditar todo lo pendiente de la línea 1" }).click();
  await dialog(page).getByLabel(/^Motivo/).selectOption({ label: "Error en el monto" });
  await dialog(page).getByRole("button", { name: "Revisar la nota de crédito" }).click();
  await expect(dialog(page).getByText(/no se puede editar, borrar ni reemplazar/)).toBeVisible();
}

test.describe("the credit note of an invoice", () => {
  test("credits a line after an explicit second step, lands on the note with its notice, and the invoice then lists it and shows what is left of each line", async ({ page, request, scenarioId }) => {
    await applyPreset(page, scenarioId, "invoicing-credit");
    await seedSession(page);
    await page.goto(INVOICE);
    await expect(page.getByRole("heading", { level: 2, name: "001-002-01-00000700" })).toBeVisible(SAVE);
    await expect(page.getByText("Esta factura no tiene notas de crédito")).toBeVisible();
    await expectNoBlockingViolations(page);

    // The dialog states are gated by the a11y matrix (credit-note-form, credit-note-form-error, credit-note-confirm): axe also counts the page behind a
    // modal under each piece of text, so its color-contrast result inside the dialog depends on where the dialog falls over the page in this journey.
    // The first step: an amount above what is left of the line is refused and nothing is sent.
    await page.getByRole("button", { name: "Emitir nota de crédito" }).click();
    await dialog(page).getByLabel(/^Importe a acreditar de la línea 2/).fill("225.01");
    await dialog(page).getByLabel(/^Motivo/).selectOption({ label: "Error en el concepto" });
    await dialog(page).getByRole("button", { name: "Revisar la nota de crédito" }).click();
    await expect(dialog(page).getByText("El importe supera lo que le queda por acreditar a esta línea.").first()).toBeVisible();

    // The second step restates the lines and the reason and says that the document cannot be undone. Nothing is sent by reaching it.
    await dialog(page).getByLabel(/^Importe a acreditar de la línea 2/).fill("100");
    await dialog(page).getByRole("button", { name: "Revisar la nota de crédito" }).click();
    await expect(dialog(page).getByText("Error en el concepto")).toBeVisible();
    await expect(dialog(page).getByText(/no se puede editar, borrar ni reemplazar/)).toBeVisible();
    await expect(dialog(page).getByText(/provisionales hasta que el contador los valide/)).toBeVisible();
    expect((await recordedCalls(request, scenarioId)).filter(POST_NOTE)).toHaveLength(0);
    await dialog(page).getByRole("button", { name: "Emitir nota de crédito" }).click();

    // The note, with its notice, lines and totals as the server computed them; a reload does not repeat the announcement.
    await expect(page).toHaveURL(/\/invoicing\/credit-notes\/[0-9a-f-]{36}$/, SAVE);
    await expect(page.getByRole("heading", { level: 2, name: NUMBER })).toBeVisible(SAVE);
    await expect(page.getByText(`Se emitió la nota de crédito ${NUMBER}.`)).toBeVisible();
    await expect(page.getByLabel("Datos de la nota de crédito").getByRole("link", { name: "001-002-01-00000700" })).toBeVisible();
    await expect(page.getByRole("table", { name: "Líneas de la nota de crédito" }).getByRole("row")).toHaveCount(2);
    await expect(page.getByLabel("Totales de la nota de crédito").getByText("100.00").first()).toBeVisible();
    await expectNoBlockingViolations(page);
    expect((await recordedCalls(request, scenarioId)).filter(POST_NOTE)).toHaveLength(1);
    await page.reload();
    await expect(page.getByRole("heading", { level: 2, name: NUMBER })).toBeVisible(SAVE);
    await expect(page.getByText(`Se emitió la nota de crédito ${NUMBER}.`)).toHaveCount(0);

    // Back to the invoice: credited, with the note listed and what is left of the second line.
    await page.getByRole("button", { name: "Ver la factura original" }).click();
    await expect(page).toHaveURL(new RegExp(`${INVOICE}$`));
    await expect(page.getByRole("link", { name: `Ver la nota de crédito ${NUMBER}` })).toBeVisible(SAVE);
    await expect(page.getByRole("table", { name: "Líneas de la factura" }).getByRole("columnheader", { name: "Por acreditar" })).toBeVisible();
    await expect(page.getByRole("table", { name: "Líneas de la factura" }).getByText("125.00").first()).toBeVisible();
    await expectNoBlockingViolations(page);
  });
});

test.describe("what stands in the way of a credit note", () => {
  test("tells in the confirmation that the account that issued the invoice cannot credit it, and keeps the dialog open", async ({ page, request, scenarioId }) => {
    await toConfirmation(page, scenarioId, "invoicing-issued");
    await dialog(page).getByRole("button", { name: "Emitir nota de crédito" }).click();

    await expect(dialog(page).getByText(/Quien emitió la factura no puede emitir su nota de crédito/)).toBeVisible(SAVE);
    await expect(dialog(page)).toBeVisible();
    expect((await recordedCalls(request, scenarioId)).filter(POST_NOTE)).toHaveLength(1);
  });

  test("tells that there is no active range of credit notes and creates no note", async ({ page, scenarioId }) => {
    await toConfirmation(page, scenarioId, "invoicing-credit-no-range");
    await dialog(page).getByRole("button", { name: "Emitir nota de crédito" }).click();

    await expect(dialog(page).getByText(/rango CAI activo de notas de crédito/)).toBeVisible(SAVE);
    await expect(page).toHaveURL(new RegExp(`${INVOICE}$`));
  });

  test("tells that a credit note does not exist, with the way back and no retry", async ({ page, scenarioId }) => {
    await applyPreset(page, scenarioId, "invoicing-credit");
    await seedSession(page);
    await page.goto("/invoicing/credit-notes/00000000-0000-4000-8000-0000000f0999");

    await expect(page.getByText("No encontramos esta nota de crédito")).toBeVisible(SAVE);
    await expect(page.getByRole("link", { name: "Volver a los pagos" })).toBeVisible();
    await expect(page.getByRole("button", { name: "Reintentar" })).toHaveCount(0);
    await expectNoBlockingViolations(page);
  });
});
