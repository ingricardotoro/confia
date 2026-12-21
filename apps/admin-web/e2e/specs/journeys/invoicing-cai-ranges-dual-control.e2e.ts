import AxeBuilder from "@axe-core/playwright";
import type { Page } from "@playwright/test";
import { A11Y_TAGS, partitionViolations } from "@confia/config/a11y";
import {
  caiRow,
  caiWrites,
  CAI_DETAIL_URL,
  CAI_RANGES_PATH,
  dialog,
  field,
  fillCaiRegistration,
  openCaiRanges,
  registerSubmit,
  resultNotice,
  SAVE_TIMEOUT,
  SEEDED_CAI,
  test,
} from "../../support/invoicing.ts";
import { expect, recordedCalls } from "../../support/scenario.ts";

// The CAI ranges with dual control (invoicing-cai-ranges cut): Accounting registers a range that SAR authorized and it is born pending; the person who
// registered it is not offered «Activar»; a Super Administrator who did not register it activates a pending range; the list then shows the consumption
// and the days remaining the server computed, and a range is suspended with a reason. The screens compute nothing: the percentage, the days and the
// alert levels are the figures the SIMULATED API sent. Real Chromium, the production build and the SIMULATED API, which repeats only the rules these
// journeys need; the real rules, with the Honduras day and the database that refuses a second active range, are the backend's.
const NEW_CAI = "Z9Y8X7-W6V5U4";

// The pages are checked with no dialog open: axe cannot tell the contrast of a text that sits over the overlay of a dialog, and the gate checks the
// dialogs of these screens with the page behind them hidden (support/a11y-matrix.ts).
async function expectNoBlockingViolations(page: Page): Promise<void> {
  const outcome = await new AxeBuilder({ page }).withTags([...A11Y_TAGS]).analyze();
  expect(partitionViolations(outcome.violations, outcome.incomplete).blocking.map((violation) => violation.id)).toEqual([]);
}

test.describe("the CAI ranges with dual control", () => {
  test("lists the ranges with the consumption, the days remaining and the alert level the server computed, ordered by the nearest deadline", async ({ page, scenarioId }) => {
    await openCaiRanges(page, scenarioId);

    await expect(page.getByRole("table", { name: "Rangos CAI de la institución" })).toBeVisible();
    await expect.poll(() => caiRow(page, SEEDED_CAI.expired.cai).count()).toBe(1);
    // The nearest deadline first: the expired range, the one at 95 %, the one at 70 %, then the pending ones and the suspended one.
    await expect
      .poll(async () => (await page.locator("tbody tr").evaluateAll((rows) => rows.map((row) => row.querySelector("a")?.textContent.trim() ?? ""))).slice(0, 3))
      .toEqual([SEEDED_CAI.expired.cai, SEEDED_CAI.critical.cai, SEEDED_CAI.active.cai]);
    const informative = caiRow(page, SEEDED_CAI.active.cai);
    await expect(informative).toContainText("70.00 % consumido");
    await expect(informative).toContainText("102 días");
    await expect(informative).toContainText("Informativa");
    await expect(informative).toContainText("Activo");
    await expect(informative.getByRole("progressbar", { name: `Consumo del rango ${SEEDED_CAI.active.cai}` })).toHaveAttribute(
      "aria-valuetext",
      /70\.00 % consumido: 700 de 1.?000 números/,
    );
    const critical = caiRow(page, SEEDED_CAI.critical.cai);
    await expect(critical).toContainText("95.00 % consumido");
    await expect(critical).toContainText("12 días");
    await expect(critical).toContainText("Crítica");
    await expect(caiRow(page, SEEDED_CAI.expired.cai)).toContainText("Vencido");
    await expect(caiRow(page, SEEDED_CAI.suspended.cai)).toContainText("Suspendido");
    await expect(caiRow(page, SEEDED_CAI.pending.cai)).toContainText("Pendiente");
    await expectNoBlockingViolations(page);
  });

  test("registers a range, which is born pending, and its registrant is offered no «Activar» but may suspend it", async ({ page, request, scenarioId }) => {
    await openCaiRanges(page, scenarioId);

    await fillCaiRegistration(page, {
      cai: NEW_CAI,
      documentType: "Factura",
      establishmentCode: "003",
      emissionPointCode: "001",
      rangeFrom: "1",
      rangeTo: "500",
      authorizedOn: "2026-12-01",
      issuanceDeadline: "2027-06-01",
    });
    await registerSubmit(page).click();

    // The server accepted it: the screen opens the detail of the new range, which says that it was registered.
    await expect(page).toHaveURL(CAI_DETAIL_URL, SAVE_TIMEOUT);
    await expect(page.getByRole("heading", { level: 2, name: NEW_CAI })).toBeVisible();
    await expect(resultNotice(page)).toContainText(`Se registró el rango «${NEW_CAI}». Queda pendiente: debe activarlo un Super Administrador distinto de usted.`);
    expect(caiWrites(await recordedCalls(request, scenarioId))).toHaveLength(1);
    await expect(page.getByText("Este rango está pendiente: todavía no se puede usar.")).toBeVisible();
    // The person registered it: the page does not offer to activate it, and the server would refuse it anyway.
    await expect(page.getByRole("button", { name: `Activar el rango ${NEW_CAI}` })).toHaveCount(0);
    await expect(page.getByRole("button", { name: `Suspender el rango ${NEW_CAI}` })).toBeVisible();
    // Nobody has activated or suspended it yet.
    await expect(page.getByText("Sin dato").first()).toBeVisible();
    await expectNoBlockingViolations(page);

    // The list shows it pending and with nothing consumed.
    await page.goto(CAI_RANGES_PATH);
    const created = caiRow(page, NEW_CAI);
    await expect(created).toContainText("Pendiente");
    await expect(created).toContainText("0.00 % consumido");
  });

  test("activates a range another account registered, and the list and the detail show it active with its consumption and the days remaining", async ({
    page,
    request,
    scenarioId,
  }) => {
    await openCaiRanges(page, scenarioId);
    await page.getByRole("link", { name: SEEDED_CAI.pending.cai, exact: true }).click();
    await expect(page.getByRole("heading", { level: 2, name: SEEDED_CAI.pending.cai })).toBeVisible();
    await expect(page.getByText("1 jul 2027").first()).toBeVisible();

    await page.getByRole("button", { name: `Activar el rango ${SEEDED_CAI.pending.cai}` }).click();

    await expect(dialog(page).getByRole("heading", { name: "Activar el rango CAI" })).toBeVisible();
    await expect(dialog(page).getByText("Quien registró el rango no puede activarlo.")).toBeVisible();
    await dialog(page).getByRole("button", { name: "Activar rango" }).click();

    await expect(dialog(page)).toBeHidden(SAVE_TIMEOUT);
    await expect(resultNotice(page)).toContainText(`Se activó el rango «${SEEDED_CAI.pending.cai}».`);
    await expect(page.getByRole("button", { name: `Activar el rango ${SEEDED_CAI.pending.cai}` })).toHaveCount(0);
    await expect(page.getByRole("button", { name: `Suspender el rango ${SEEDED_CAI.pending.cai}` })).toBeVisible();
    await expect(page.getByText("0.00 % consumido").first()).toBeVisible();
    await expect(page.getByText("200 días").first()).toBeVisible();
    expect(caiWrites(await recordedCalls(request, scenarioId)).map((call) => call.path)).toEqual([`/api/v1/invoicing/cai-ranges/${SEEDED_CAI.pending.id}/activation`]);

    await page.getByRole("navigation", { name: "Ruta de navegación" }).getByRole("link", { name: "Rangos CAI" }).click();

    await expect(page).toHaveURL(/\/invoicing\/cai-ranges$/);
    const activated = caiRow(page, SEEDED_CAI.pending.cai);
    await expect(activated).toContainText("Activo");
    await expect(activated).toContainText("0.00 % consumido");
    await expect(activated).toContainText("200 días");
    await expectNoBlockingViolations(page);
  });

  test("suspends a range with a reason, asks for one first, and offers no way back", async ({ page, request, scenarioId }) => {
    await openCaiRanges(page, scenarioId);
    await page.getByRole("link", { name: SEEDED_CAI.active.cai, exact: true }).click();
    await expect(page.getByRole("heading", { level: 2, name: SEEDED_CAI.active.cai })).toBeVisible();
    await expect(page.getByText("70.00 % consumido").first()).toBeVisible();
    await page.getByRole("button", { name: `Suspender el rango ${SEEDED_CAI.active.cai}` }).click();
    await expect(dialog(page).getByRole("heading", { name: "Suspender el rango CAI" })).toBeVisible();
    await expect(dialog(page).getByText("Un rango suspendido no se puede reactivar")).toBeVisible();

    await dialog(page).getByRole("button", { name: "Suspender rango" }).click();

    await expect(field(page, "Motivo de la suspensión")).toHaveAccessibleDescription(/Este dato es obligatorio\./);
    await expect(dialog(page)).toBeVisible();
    expect(caiWrites(await recordedCalls(request, scenarioId))).toEqual([]);
    await field(page, "Motivo de la suspensión").fill("Se perdió el talonario físico del punto de emisión.");
    await dialog(page).getByRole("button", { name: "Suspender rango" }).click();

    await expect(dialog(page)).toBeHidden(SAVE_TIMEOUT);
    await expect(resultNotice(page)).toContainText(`Se suspendió el rango «${SEEDED_CAI.active.cai}».`);
    await expect(page.getByText("Este rango está suspendido y no se puede reactivar.")).toBeVisible();
    await expect(page.getByText("Se perdió el talonario físico del punto de emisión.")).toBeVisible();
    await expect(page.getByRole("button", { name: `Suspender el rango ${SEEDED_CAI.active.cai}` })).toHaveCount(0);
    await expect(page.getByRole("button", { name: `Activar el rango ${SEEDED_CAI.active.cai}` })).toHaveCount(0);
    expect(caiWrites(await recordedCalls(request, scenarioId)).map((call) => call.path)).toEqual([`/api/v1/invoicing/cai-ranges/${SEEDED_CAI.active.id}/suspension`]);
    await expectNoBlockingViolations(page);

    await page.getByRole("navigation", { name: "Ruta de navegación" }).getByRole("link", { name: "Rangos CAI" }).click();

    await expect(caiRow(page, SEEDED_CAI.active.cai)).toContainText("Suspendido");
  });
});
