import AxeBuilder from "@axe-core/playwright";
import type { Page } from "@playwright/test";
import { A11Y_TAGS, partitionViolations } from "@confia/config/a11y";
import { applyPreset, test } from "../../support/invoicing.ts";
import { enterModule } from "../../support/navigation.ts";
import { expect, recordedCalls, seedSession } from "../../support/scenario.ts";

// The continuity of the fiscal correlatives, from the area «Reportes» to the detail of a range and back: the four seeded ranges (calm, with an unjustified gap, suspended with numbers not
// used, and a credit note range with no document) with the gaps in words, the numbers left named by the status of the range, the filters and the order that the server applies, the detail with
// its intervals and its voided numbers (the decision behind each, never the text of a reason), and what stands in the way: no ranges, a read that fails, an account the server refuses and a
// role without the permissions. Against the SIMULATED API, which repeats only the counts these journeys need: the real counting is the backend's.
const REPORT = "/reports/sequence-continuity";
const CALM = { id: "00000000-0000-4000-8000-0000000c0001", cai: "A1B2C3-D4E5F6-A7B8C9-D0E1F2-A3B4C5-D6" };
const DEFECT = { id: "00000000-0000-4000-8000-0000000c0003", cai: "B1B2C3-B4B5B6-B7B8B9-B0B1B2-B3B4B5-B6" };
const CLOSED = { cai: "F1F2F3-F4F5F6-F7F8F9-F0F1F2-F3F4F5-F6" };
const CREDIT = { cai: "C1C2C3-C4C5C6-C7C8C9-C0C1C2-C3C4C5-C6" };
const LOAD = { timeout: 20_000 } as const;
const tableOf = (page: Page) => page.getByRole("table", { name: "Continuidad de correlativos por rango CAI" });
const rowOf = (page: Page, cai: string) => tableOf(page).getByRole("row", { name: new RegExp(cai.slice(0, 6)) });

async function expectNoBlockingViolations(page: Page): Promise<void> {
  const outcome = await new AxeBuilder({ page }).withTags([...A11Y_TAGS]).analyze();
  expect(partitionViolations(outcome.violations, outcome.incomplete).blocking.map((violation) => violation.id)).toEqual([]);
}

/** Opens the report the way a person does: the module «Reportes» and its entry, with a preset already applied when one is given. */
async function openReport(page: Page, scenarioId: string, preset?: string): Promise<void> {
  if (preset !== undefined) await applyPreset(page, scenarioId, preset);
  await seedSession(page);
  await enterModule(page, "Reportes");
  await page.getByRole("navigation", { name: "Navegación principal" }).getByRole("link", { name: "Continuidad de correlativos", exact: true }).click();
  await expect(page).toHaveURL(/\/reports\/sequence-continuity$/);
  await expect(page.getByRole("heading", { level: 1, name: "Reportes" })).toBeVisible();
  await expect(page.getByRole("heading", { level: 2, name: "Continuidad de correlativos" })).toBeVisible();
}

test.describe("the list of ranges", () => {
  test("shows each range with its figures, the unjustified gaps in words and the numbers left named by the status, and states that the values are pending validation", async ({ page, scenarioId }) => {
    await openReport(page, scenarioId);

    await expect(page.getByText(/PENDIENTE DE VALIDACIÓN/)).toBeVisible();
    await expect(tableOf(page).getByRole("row")).toHaveCount(5, LOAD);
    // Zero is the calm state and an open range has numbers «disponibles».
    await expect(rowOf(page, CALM.cai)).toContainText("Sin huecos");
    await expect(rowOf(page, CALM.cai)).toContainText("Sin defectos");
    await expect(rowOf(page, CALM.cai)).toContainText("993 disponibles");
    // A gap is a severe integrity defect, told with text.
    await expect(rowOf(page, DEFECT.cai)).toContainText("3 huecos sin justificar");
    await expect(rowOf(page, DEFECT.cai)).toContainText("Defecto de integridad");
    // A suspended range leaves numbers «no utilizados», which are not gaps.
    await expect(rowOf(page, CLOSED.cai)).toContainText("180 no utilizados");
    await expect(rowOf(page, CLOSED.cai)).toContainText("Sin huecos");
    await expect(rowOf(page, CLOSED.cai)).toContainText("Suspendido");
    await expectNoBlockingViolations(page);
  });

  test("filters by type of document and by status in the address, and clears the filters", async ({ page, scenarioId }) => {
    await openReport(page, scenarioId);
    await expect(tableOf(page).getByRole("row")).toHaveCount(5, LOAD);

    await page.getByLabel("Tipo de documento").selectOption({ label: "Nota de crédito" });
    await expect(page).toHaveURL(/documentType=credit_note/);
    await expect(tableOf(page).getByRole("row")).toHaveCount(2, LOAD);
    await expect(rowOf(page, CREDIT.cai)).toContainText("200 disponibles");

    await page.getByLabel("Estado", { exact: true }).selectOption({ label: "Suspendido" });
    await expect(page).toHaveURL(/status=suspended/);
    await expect(page.getByText("Ningún registro coincide con los filtros")).toBeVisible(LOAD);

    await page.getByRole("button", { name: "Quitar filtros" }).click();
    await expect(page).not.toHaveURL(/status=|documentType=/);
    await expect(tableOf(page).getByRole("row")).toHaveCount(5, LOAD);
  });

  test("asks the server for the order of the first number, and keeps it in the address", async ({ page, scenarioId }) => {
    await openReport(page, scenarioId);
    await expect(tableOf(page).getByRole("row")).toHaveCount(5, LOAD);

    await tableOf(page).getByRole("button", { name: /^Rango/ }).click();

    await expect(page).toHaveURL(/sort=rangeFrom/);
    await expect(tableOf(page).getByRole("row")).toHaveCount(5, LOAD);
  });

  test("reads and never writes: every call to the report is a GET", async ({ page, request, scenarioId }) => {
    await openReport(page, scenarioId);
    await expect(tableOf(page).getByRole("row")).toHaveCount(5, LOAD);

    const calls = (await recordedCalls(request, scenarioId)).filter((call) => call.path.includes("/sequence-continuity"));
    expect(calls.length).toBeGreaterThan(0);
    expect(calls.every((call) => call.method === "GET")).toBe(true);
  });
});

test.describe("the detail of a range", () => {
  test("a range with an unjustified gap says so as a severe defect, lists its intervals and shows a voided number with no approved decision next to one that has it", async ({ page, scenarioId }) => {
    await openReport(page, scenarioId);

    await page.getByRole("link", { name: `Ver la continuidad del rango CAI ${DEFECT.cai}` }).click();

    await expect(page).toHaveURL(new RegExp(`${REPORT}/${DEFECT.id}$`));
    await expect(page.getByRole("heading", { level: 2, name: `Continuidad del rango ${DEFECT.cai}` })).toBeVisible(LOAD);
    await expect(page.getByText("Defecto de integridad grave")).toBeVisible();
    await expect(page.getByText(/Hay 3 números sin justificar\./)).toBeVisible();
    const intervals = page.getByRole("table", { name: "Números consumidos sin documento" });
    await expect(intervals.getByRole("row")).toHaveCount(2);
    await expect(intervals.getByRole("row").nth(1)).toContainText("6");
    const voided = page.getByRole("table", { name: "Números anulados" });
    await expect(voided.getByRole("row", { name: /00000009/ })).toContainText("Sin decisión aprobada");
    await expect(voided.getByRole("row", { name: /00000011/ })).toContainText("Justificado");
    await expect(voided.getByRole("row", { name: /00000011/ })).toContainText("Pago registrado por error");
    await expectNoBlockingViolations(page);

    await page.getByRole("navigation", { name: "Ruta de navegación" }).getByRole("link", { name: "Continuidad de correlativos", exact: true }).click();
    await expect(page).toHaveURL(/\/reports\/sequence-continuity$/);
  });

  test("a calm range says there is no gap, and its voided number shows the decision that backs it, with the reason of the catalog", async ({ page, scenarioId }) => {
    await openReport(page, scenarioId);

    await page.getByRole("link", { name: `Ver la continuidad del rango CAI ${CALM.cai}` }).click();

    await expect(page.getByRole("heading", { level: 2, name: `Continuidad del rango ${CALM.cai}` })).toBeVisible(LOAD);
    await expect(page.getByText("Sin huecos sin justificar")).toBeVisible();
    await expect(page.getByText("Ningún número consumido carece de documento.")).toBeVisible();
    await expect(page.getByText("Defecto de integridad grave")).toHaveCount(0);
    const voided = page.getByRole("table", { name: "Números anulados" });
    await expect(voided.getByRole("row", { name: /00000003/ })).toContainText("Justificado");
    await expect(voided.getByRole("row", { name: /00000003/ })).toContainText("Factura emitida por error");
    await expectNoBlockingViolations(page);
  });

  test("a closed range says its numbers are not used and shows no voided number, with a way forward", async ({ page, scenarioId }) => {
    await openReport(page, scenarioId);

    await page.getByRole("link", { name: `Ver la continuidad del rango CAI ${CLOSED.cai}` }).click();

    await expect(page.getByRole("heading", { level: 2, name: `Continuidad del rango ${CLOSED.cai}` })).toBeVisible(LOAD);
    await expect(page.getByText("Números no utilizados", { exact: true })).toBeVisible();
    await expect(page.getByText("Este rango no tiene números anulados")).toBeVisible();
    await expect(page.getByRole("button", { name: "Actualizar la lista" })).toBeVisible();
  });

  test("a range that does not exist is told plainly, with the way back to the list", async ({ page, scenarioId }) => {
    await applyPreset(page, scenarioId, "default");
    await seedSession(page);
    await page.goto(`${REPORT}/00000000-0000-4000-8000-0000000c0999`);

    await expect(page.getByText("No encontramos este rango")).toBeVisible(LOAD);
    await expectNoBlockingViolations(page);
    await page.getByRole("link", { name: "Volver a la continuidad de correlativos" }).click();
    await expect(page).toHaveURL(/\/reports\/sequence-continuity$/);
  });
});

test.describe("what stands in the way", () => {
  test("an institution with no ranges is told so, with a way to read the list again", async ({ page, scenarioId }) => {
    await openReport(page, scenarioId, "invoicing-continuity-empty");

    await expect(page.getByText("Todavía no hay rangos CAI que revisar")).toBeVisible(LOAD);
    await expect(page.getByRole("button", { name: "Actualizar la lista" })).toBeVisible();
    await expectNoBlockingViolations(page);
  });

  test("a read that fails says what to do and loads the list on retry", async ({ page, scenarioId }) => {
    await openReport(page, scenarioId, "invoicing-server-error");

    await expect(page.getByText("No se pudo cargar la continuidad de correlativos")).toBeVisible(LOAD);
    await expectNoBlockingViolations(page);
    await page.getByRole("button", { name: "Reintentar" }).click();
    await expect(tableOf(page).getByRole("row")).toHaveCount(5, LOAD);
  });

  test("an account the server refuses is told it has no access to the report", async ({ page, scenarioId }) => {
    await applyPreset(page, scenarioId, "invoicing-continuity-forbidden");
    await seedSession(page);
    await page.goto(`${REPORT}/${CALM.id}`);

    await expect(page.getByText("No tiene acceso a este reporte")).toBeVisible(LOAD);
  });
});

test.describe("who sees the report", () => {
  test("the auditor, who holds both permissions, is offered the module and opens the report", async ({ page, scenarioId }) => {
    await openReport(page, scenarioId, "role-auditor");

    await expect(tableOf(page).getByRole("row")).toHaveCount(5, LOAD);
  });

  test("the cashier is not offered the module, and the address says «Sin acceso» without asking the server", async ({ page, request, scenarioId }) => {
    await applyPreset(page, scenarioId, "role-cashier");
    await seedSession(page);

    await expect(page.getByRole("heading", { level: 1, name: "Inicio", exact: true })).toBeVisible();
    await expect(page.getByRole("navigation", { name: "Módulos" }).getByRole("link", { name: "Reportes", exact: true })).toHaveCount(0);
    await page.goto(REPORT);
    await expect(page.getByRole("heading", { level: 1, name: "Sin acceso" })).toBeVisible(LOAD);
    expect((await recordedCalls(request, scenarioId)).filter((call) => call.path.includes("/sequence-continuity"))).toEqual([]);
  });
});
