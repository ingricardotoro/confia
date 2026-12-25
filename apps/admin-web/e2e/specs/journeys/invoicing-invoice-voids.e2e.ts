import AxeBuilder from "@axe-core/playwright";
import type { Page } from "@playwright/test";
import { A11Y_TAGS, partitionViolations } from "@confia/config/a11y";
import { applyPreset, dialog, test } from "../../support/charges.ts";
import { expect, recordedCalls, seedSession } from "../../support/scenario.ts";

// The void of an invoice, from its detail to the inbox and back: the action only where it applies, the request with its reason and its words (checked before it is sent), the one
// request with its Idempotency-Key, the pending request that the invoice and the inbox show and that the account that asked cannot decide, the approval that asks for the word ANULAR
// and leaves the invoice voided, the rejection that leaves it issued, and what stands in the way: the day of the issuance that passed, the invoice the account issued itself, a request
// that does not exist, and an inbox with nothing in it. Against the SIMULATED API, which repeats only the rules these journeys need: the real rules are the backend's.
const INVOICE = "/invoicing/invoices/00000000-0000-4000-8000-0000000e0001";
const INBOX = "/invoicing/void-requests";
const NUMBER = "001-002-01-00000700";
const WORDS = "La factura se emitió con el receptor equivocado";
const SAVE = { timeout: 15_000 } as const;
const POST_REQUEST = (call: { method: string; path: string }) => call.method === "POST" && call.path.endsWith("/void-requests");
const POST_APPROVAL = (call: { method: string; path: string }) => call.method === "POST" && call.path.endsWith("/approval");
const POST_REJECTION = (call: { method: string; path: string }) => call.method === "POST" && call.path.endsWith("/rejection");

async function expectNoBlockingViolations(page: Page): Promise<void> {
  const outcome = await new AxeBuilder({ page }).withTags([...A11Y_TAGS]).analyze();
  expect(partitionViolations(outcome.violations, outcome.incomplete).blocking.map((violation) => violation.id)).toEqual([]);
}

async function openInvoice(page: Page, scenarioId: string, preset: string): Promise<void> {
  await applyPreset(page, scenarioId, preset);
  await seedSession(page);
  await page.goto(INVOICE);
  await expect(page.getByRole("heading", { level: 2, name: NUMBER })).toBeVisible(SAVE);
}

test.describe("the request to void an invoice", () => {
  test("asks for the void with a reason and words, sends one request, shows it pending on the invoice and in the inbox, and offers no decision to the account that asked", async ({ page, request, scenarioId }) => {
    await openInvoice(page, scenarioId, "invoicing-void");
    await expect(page.getByRole("button", { name: "Solicitar anulación" })).toBeVisible();
    await expect(page.getByText(/no tiene solicitudes de anulación/)).toBeVisible();
    await expectNoBlockingViolations(page);

    // The form checks the reason and the words before anything is sent (the dialog states are gated by the a11y matrix).
    await page.getByRole("button", { name: "Solicitar anulación" }).click();
    await dialog(page).getByRole("button", { name: "Solicitar anulación" }).click();
    await expect(dialog(page).getByLabel(/^Motivo/)).toHaveAttribute("aria-invalid", "true");
    await expect(dialog(page).getByLabel(/^Explicación/)).toHaveAttribute("aria-invalid", "true");
    expect((await recordedCalls(request, scenarioId)).filter(POST_REQUEST)).toHaveLength(0);

    await dialog(page).getByLabel(/^Motivo/).selectOption({ label: "Factura emitida por error" });
    await dialog(page).getByLabel(/^Explicación/).fill("muy corto");
    await dialog(page).getByRole("button", { name: "Solicitar anulación" }).click();
    await expect(dialog(page).getByLabel(/^Explicación/)).toHaveAttribute("aria-invalid", "true");
    expect((await recordedCalls(request, scenarioId)).filter(POST_REQUEST)).toHaveLength(0);

    await dialog(page).getByLabel(/^Explicación/).fill(WORDS);
    await dialog(page).getByRole("button", { name: "Solicitar anulación" }).click();

    await expect(page.getByText(/La solicitud de anulación quedó registrada y pendiente/)).toBeVisible(SAVE);
    await expect(page.getByRole("region", { name: "Anulación" }).getByText("Pendiente de decisión").first()).toBeVisible(SAVE);
    await expect(page.getByText(WORDS)).toBeVisible();
    await expect(page.getByText("Usted hizo esta solicitud, así que otra persona debe decidirla.")).toBeVisible();
    await expect(page.getByRole("button", { name: "Solicitar anulación" })).toHaveCount(0);
    await expect(page.getByRole("button", { name: "Aprobar" })).toHaveCount(0);
    await expect(page.getByRole("button", { name: "Rechazar" })).toHaveCount(0);
    await expectNoBlockingViolations(page);
    const sent = (await recordedCalls(request, scenarioId)).filter(POST_REQUEST);
    expect(sent).toHaveLength(1);

    // The request opens from the invoice, with the same words and the same note, and the inbox lists it.
    await page.getByRole("link", { name: "Ver la solicitud de anulación" }).click();
    await expect(page).toHaveURL(/\/invoicing\/void-requests\/[0-9a-f-]{36}$/, SAVE);
    await expect(page.getByRole("heading", { level: 2, name: `Anulación de la factura ${NUMBER}` })).toBeVisible(SAVE);
    await expect(page.getByText("Usted hizo esta solicitud, así que otra persona debe decidirla.")).toBeVisible();
    await expect(page.getByRole("button", { name: "Aprobar" })).toHaveCount(0);
    await expectNoBlockingViolations(page);
    await page.goto(INBOX);
    await expect(page.getByRole("table", { name: "Solicitudes de anulación de factura" }).getByRole("row", { name: new RegExp(NUMBER) })).toBeVisible(SAVE);
    await expectNoBlockingViolations(page);
  });

  test("keeps the invoice issued and tells that the day of the issuance passed, when the server refuses the approval", async ({ page, request, scenarioId }) => {
    await openInvoice(page, scenarioId, "invoicing-void-window-closed");
    await page.getByRole("button", { name: "Aprobar" }).click();
    await dialog(page).getByLabel(/Para confirmar, escribir ANULAR/).fill("ANULAR");
    await dialog(page).getByRole("button", { name: "Anular la factura" }).click();

    await expect(dialog(page).getByText(/solo el mismo día de Honduras en que se emitió/)).toBeVisible(SAVE);
    await expect(dialog(page)).toBeVisible();
    expect((await recordedCalls(request, scenarioId)).filter(POST_APPROVAL)).toHaveLength(1);
  });
});

test.describe("the decision of a request to void", () => {
  test("approves it after the word ANULAR, leaves the invoice voided with its number kept, and the inbox shows the request approved", async ({ page, request, scenarioId }) => {
    await openInvoice(page, scenarioId, "invoicing-void-pending");
    await expect(page.getByRole("region", { name: "Anulación" }).getByText("Pendiente de decisión").first()).toBeVisible();
    await expect(page.getByRole("button", { name: "Solicitar anulación" })).toHaveCount(0);
    await expectNoBlockingViolations(page);

    // The approval asks for the word: the button stays disabled until it is typed, and nothing is sent by opening the dialog.
    await page.getByRole("button", { name: "Aprobar" }).click();
    const confirm = dialog(page).getByRole("button", { name: "Anular la factura" });
    await expect(dialog(page).getByText(/su número queda consumido y no se reutiliza/)).toBeVisible();
    await expect(confirm).toBeDisabled();
    await dialog(page).getByLabel(/Para confirmar, escribir ANULAR/).fill("anular");
    await expect(confirm).toBeDisabled();
    await dialog(page).getByLabel(/Para confirmar, escribir ANULAR/).fill("ANULAR");
    await expect(confirm).toBeEnabled();
    expect((await recordedCalls(request, scenarioId)).filter(POST_APPROVAL)).toHaveLength(0);
    await confirm.click();

    await expect(page.getByText("La factura quedó anulada. Su número no se reutiliza.")).toBeVisible(SAVE);
    await expect(page.getByText(/Esta factura está anulada\. Su número queda consumido y no se reutiliza/)).toBeVisible(SAVE);
    await expect(page.getByLabel("Datos de la factura").getByText("Anulada").first()).toBeVisible();
    await expect(page.getByRole("button", { name: "Aprobar" })).toHaveCount(0);
    await expect(page.getByRole("button", { name: "Solicitar anulación" })).toHaveCount(0);
    await expect(page.getByRole("button", { name: "Emitir nota de crédito" })).toHaveCount(0);
    await expectNoBlockingViolations(page);
    expect((await recordedCalls(request, scenarioId)).filter(POST_APPROVAL)).toHaveLength(1);

    await page.goto(`${INBOX}?status=APPROVED`);
    await expect(page.getByRole("table", { name: "Solicitudes de anulación de factura" }).getByRole("row", { name: new RegExp(NUMBER) })).toBeVisible(SAVE);
    await expect(page.getByRole("table", { name: "Solicitudes de anulación de factura" }).getByText("Aprobada")).toBeVisible();
  });

  test("rejects it from the detail of the request, leaves the invoice issued, and the inbox filter asks the server for the state", async ({ page, request, scenarioId }) => {
    await applyPreset(page, scenarioId, "invoicing-void-pending");
    await seedSession(page);
    await page.goto(INBOX);
    const table = page.getByRole("table", { name: "Solicitudes de anulación de factura" });
    await expect(table.getByRole("row", { name: new RegExp(NUMBER) })).toBeVisible(SAVE);
    await page.getByRole("combobox", { name: "Estado" }).selectOption({ label: "Vencida" });
    await expect(page).toHaveURL(/status=EXPIRED/);
    await expect(page.getByText("Ningún registro coincide con los filtros")).toBeVisible(SAVE);
    await page.getByRole("combobox", { name: "Estado" }).selectOption({ label: "Pendiente de decisión" });
    await expect(table.getByRole("row", { name: new RegExp(NUMBER) })).toBeVisible(SAVE);

    await table.getByRole("link", { name: `Ver la solicitud de anulación de la factura ${NUMBER}` }).click();
    await expect(page).toHaveURL(/\/invoicing\/void-requests\/[0-9a-f-]{36}$/, SAVE);
    await page.getByRole("button", { name: "Rechazar" }).click();
    await expect(dialog(page).getByText(/la factura sigue emitida/)).toBeVisible();
    await dialog(page).getByRole("button", { name: "Rechazar anulación" }).click();

    await expect(page.getByText("La solicitud de anulación quedó rechazada. La factura sigue emitida.")).toBeVisible(SAVE);
    await expect(page.getByText("Esta solicitud fue rechazada. La factura sigue emitida.")).toBeVisible(SAVE);
    expect((await recordedCalls(request, scenarioId)).filter(POST_REJECTION)).toHaveLength(1);
    await page.getByRole("button", { name: "Ver la factura" }).click();
    await expect(page.getByRole("heading", { level: 2, name: NUMBER })).toBeVisible(SAVE);
    await expect(page.getByLabel("Datos de la factura").getByText("Emitida").first()).toBeVisible();
    await expect(page.getByRole("button", { name: "Solicitar anulación" })).toBeVisible();
  });

  test("offers no decision to the account that issued the invoice, and says that another person must decide", async ({ page, scenarioId }) => {
    await openInvoice(page, scenarioId, "invoicing-void-issuer");

    await expect(page.getByText("Usted emitió esta factura, así que otra persona debe decidir su anulación.")).toBeVisible();
    await expect(page.getByRole("button", { name: "Aprobar" })).toHaveCount(0);
    await expect(page.getByRole("button", { name: "Rechazar" })).toHaveCount(0);
  });
});

test.describe("the inbox of void requests", () => {
  test("tells that there are no requests, with the way to the payments", async ({ page, scenarioId }) => {
    await applyPreset(page, scenarioId, "invoicing-void");
    await seedSession(page);
    await page.goto(INBOX);

    await expect(page.getByText("Todavía no hay solicitudes de anulación")).toBeVisible(SAVE);
    await expect(page.getByRole("button", { name: "Ir a los pagos" })).toBeVisible();
    await expectNoBlockingViolations(page);
  });

  test("tells that a request does not exist, with the way back and no retry", async ({ page, scenarioId }) => {
    await applyPreset(page, scenarioId, "invoicing-void");
    await seedSession(page);
    await page.goto(`${INBOX}/00000000-0000-4000-8000-0000000a0999`);

    await expect(page.getByText("No encontramos esta solicitud")).toBeVisible(SAVE);
    await expect(page.getByRole("link", { name: "Volver a las anulaciones" })).toBeVisible();
    await expect(page.getByRole("button", { name: "Reintentar" })).toHaveCount(0);
    await expectNoBlockingViolations(page);
  });
});
