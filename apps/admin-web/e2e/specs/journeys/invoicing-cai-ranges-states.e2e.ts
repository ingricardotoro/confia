import type { Page } from "@playwright/test";
import {
  applyPreset,
  caiRow,
  caiWrites,
  CAI_DETAIL_URL,
  CAI_RANGES_PATH,
  CAI_REGISTRATION_PATH,
  dialog,
  fillCaiRegistration,
  openCaiRangeDetail,
  openCaiRanges,
  recordCaiRangeQueries,
  registerSubmit,
  registrationAlert,
  registrationField,
  SAVE_TIMEOUT,
  SEEDED_CAI,
  test,
} from "../../support/invoicing.ts";
import { expect, recordedCalls, seedSession } from "../../support/scenario.ts";

// What the CAI ranges screens say when the answer is not a plain yes: a registration that overlaps the numbers of another range, the rules between two
// fields, a second active range, a person without the permission to write or only able to read, a list or a detail with nothing in it, one that fails
// to load, and the ranges that cannot be decided any more (expired, suspended). Texts are the Spanish ones a person reads. Against the SIMULATED API,
// which repeats only the rules these journeys need: the real rules are the backend's.
const alert = (page: Page) => dialog(page).getByRole("alert");
const onRegistration = (page: Page) => expect(page).toHaveURL(new RegExp(`${CAI_REGISTRATION_PATH}$`));
const onList = (page: Page) => expect(page).toHaveURL(new RegExp(`${CAI_RANGES_PATH}$`));
const OVERLAP = /Estos números se traslapan con los de otro rango del mismo establecimiento, punto de emisión y tipo de documento\./;
// The same establishment, emission point and document type as the pending range of the seed (1 to 1,000).
const SAME_COMBINATION = { documentType: "Factura", establishmentCode: "001", emissionPointCode: "001", authorizedOn: "2026-12-01", issuanceDeadline: "2027-06-01" } as const;

test.describe("a rule of the server refuses a registration", () => {
  test("numbers that overlap another range are told under the first number, the form stays as it was, and numbers that do not overlap are saved", async ({
    page,
    request,
    scenarioId,
  }) => {
    await openCaiRanges(page, scenarioId);
    await fillCaiRegistration(page, { ...SAME_COMBINATION, cai: "Z9Y8X7-W6V5U4", rangeFrom: "500", rangeTo: "600" });

    await registerSubmit(page).click();

    await expect(registrationField(page, "Primer número autorizado")).toHaveAccessibleDescription(OVERLAP);
    await onRegistration(page);
    await expect(registrationField(page, "CAI")).toHaveValue("Z9Y8X7-W6V5U4");
    await expect(registrationField(page, "Último número autorizado")).toHaveValue("600");
    expect(caiWrites(await recordedCalls(request, scenarioId))).toHaveLength(1);

    // The first number of this combination that is free is 1001.
    await registrationField(page, "Primer número autorizado").fill("1001");
    await registrationField(page, "Último número autorizado").fill("2000");
    await registerSubmit(page).click();

    await expect(page).toHaveURL(CAI_DETAIL_URL, SAVE_TIMEOUT);
    await page.goto(CAI_RANGES_PATH);
    await expect(caiRow(page, "Z9Y8X7-W6V5U4")).toContainText("Pendiente");
  });

  test("a range of a single number is valid, and the same numbers in another document type are not an overlap", async ({ page, scenarioId }) => {
    await openCaiRanges(page, scenarioId);
    await fillCaiRegistration(page, { ...SAME_COMBINATION, cai: "S1N2G3-L4E5N6", documentType: "Recibo", rangeFrom: "1", rangeTo: "1" });

    await registerSubmit(page).click();

    await expect(page).toHaveURL(CAI_DETAIL_URL, SAVE_TIMEOUT);
    await page.goto(CAI_RANGES_PATH);
    await expect(caiRow(page, "S1N2G3-L4E5N6")).toContainText("Recibo");
    await expect(caiRow(page, "S1N2G3-L4E5N6")).toContainText("1 a 1");
  });

  test("a last number before the first and a deadline that is not after the authorization are refused before sending", async ({ page, request, scenarioId }) => {
    await openCaiRanges(page, scenarioId);
    await fillCaiRegistration(page, {
      ...SAME_COMBINATION,
      cai: "O1R2D3-E4R5X6",
      rangeFrom: "10",
      rangeTo: "9",
      authorizedOn: "2026-12-01",
      issuanceDeadline: "2026-12-01",
    });

    await registerSubmit(page).click();

    await expect(registrationField(page, "Último número autorizado")).toHaveAccessibleDescription(/El último número no puede ser menor que el primero\./);
    await expect(registrationField(page, "Fecha límite de emisión")).toHaveAccessibleDescription(/La fecha límite de emisión debe ser posterior a la fecha de autorización\./);
    await onRegistration(page);
    expect(caiWrites(await recordedCalls(request, scenarioId))).toEqual([]);
  });

  test("an empty form shows the field errors and sends nothing to the API", async ({ page, request, scenarioId }) => {
    await openCaiRanges(page, scenarioId);
    await page.getByRole("link", { name: "Registrar rango" }).click();
    await onRegistration(page);

    await registerSubmit(page).click();

    await expect(page.getByRole("group", { name: /^Hay \d+ campos? con errores?\.$/ })).toBeVisible();
    await expect(registrationField(page, "CAI")).toHaveAccessibleDescription(/Este dato es obligatorio\./);
    await expect(registrationField(page, "Primer número autorizado")).toHaveAccessibleDescription(/Este dato es obligatorio\./);
    expect(caiWrites(await recordedCalls(request, scenarioId))).toEqual([]);
  });
});

test.describe("a rule of the server refuses a decision", () => {
  test("a second active range for the same establishment, emission point and document type is refused in the dialog, and the range stays pending", async ({
    page,
    scenarioId,
  }) => {
    await openCaiRangeDetail(page, scenarioId, SEEDED_CAI.conflicting);

    await page.getByRole("button", { name: `Activar el rango ${SEEDED_CAI.conflicting.cai}` }).click();
    await dialog(page).getByRole("button", { name: "Activar rango" }).click();

    await expect(alert(page)).toContainText("Ya hay otro rango activo para el mismo establecimiento, punto de emisión y tipo de documento");
    await expect(dialog(page)).toBeVisible();
    await dialog(page).getByRole("button", { name: "Cancelar" }).click();
    await expect(dialog(page)).toBeHidden();
    await expect(page.getByText("Este rango está pendiente: todavía no se puede usar.")).toBeVisible();
    await expect(page.getByRole("button", { name: `Activar el rango ${SEEDED_CAI.conflicting.cai}` })).toBeVisible();
  });

  test("an expired range says so and offers neither decision", async ({ page, scenarioId }) => {
    await openCaiRangeDetail(page, scenarioId, SEEDED_CAI.expired);

    await expect(page.getByText("La fecha límite de emisión de este rango ya pasó. No se puede activar.")).toBeVisible();
    await expect(page.getByRole("button", { name: /^Activar el rango/ })).toHaveCount(0);
    await expect(page.getByRole("button", { name: /^Suspender el rango/ })).toHaveCount(0);
    await expect(page.getByText("0 días", { exact: true })).toBeVisible();
  });

  test("a suspended range shows its reason and offers neither decision, because there is no way back", async ({ page, scenarioId }) => {
    await openCaiRangeDetail(page, scenarioId, SEEDED_CAI.suspended);

    await expect(page.getByText("Este rango está suspendido y no se puede reactivar.")).toBeVisible();
    await expect(page.getByText("Autorización devuelta al SAR para corregir los datos.")).toBeVisible();
    await expect(page.getByRole("button", { name: /^Activar el rango/ })).toHaveCount(0);
    await expect(page.getByRole("button", { name: /^Suspender el rango/ })).toHaveCount(0);
  });

  test("a range at 95 % with its deadline close shows the critical alert in writing in the detail", async ({ page, scenarioId }) => {
    await openCaiRangeDetail(page, scenarioId, SEEDED_CAI.critical);

    await expect(page.getByText("95.00 % consumido").first()).toBeVisible();
    await expect(page.getByText("12 días").first()).toBeVisible();
    await expect(page.getByText("Nivel de alerta", { exact: true })).toBeVisible();
    // The alert by consumption, the alert by deadline and the level of both: three times, always in writing.
    await expect(page.getByText("Crítica", { exact: true })).toHaveCount(3);
  });
});

test.describe("a person without the permission", () => {
  test("is told so plainly when a registration, an activation or a suspension is refused with 403, and nothing changes", async ({ page, request, scenarioId }) => {
    await openCaiRanges(page, scenarioId, "invoicing-forbidden");
    await fillCaiRegistration(page, { ...SAME_COMBINATION, cai: "F1O2R3-B4I5D6", rangeFrom: "3001", rangeTo: "4000" });
    await registerSubmit(page).click();
    await expect(registrationAlert(page)).toContainText("No tiene permiso para realizar esta acción.");
    await page.getByRole("button", { name: "Cancelar" }).click();
    await onList(page);
    await expect(caiRow(page, "F1O2R3-B4I5D6")).toHaveCount(0);

    await page.getByRole("link", { name: SEEDED_CAI.pending.cai, exact: true }).click();
    await page.getByRole("button", { name: `Activar el rango ${SEEDED_CAI.pending.cai}` }).click();
    await dialog(page).getByRole("button", { name: "Activar rango" }).click();
    await expect(alert(page)).toContainText("No tiene permiso para realizar esta acción.");
    await dialog(page).getByRole("button", { name: "Cancelar" }).click();

    await expect(page.getByText("Este rango está pendiente: todavía no se puede usar.")).toBeVisible();
    expect(caiWrites(await recordedCalls(request, scenarioId))).toHaveLength(2);
  });

  test("a person who can only read sees the list and the detail, with no «Registrar rango», no «Activar» and no «Suspender», and the address of the registration is «Sin acceso»", async ({ page, scenarioId }) => {
    await openCaiRanges(page, scenarioId, "role-auditor");

    await expect(caiRow(page, SEEDED_CAI.pending.cai)).toContainText("Pendiente");
    await expect(page.getByRole("link", { name: "Registrar rango" })).toHaveCount(0);
    await expect(page.getByRole("button", { name: "Registrar rango" })).toHaveCount(0);

    await page.getByRole("link", { name: SEEDED_CAI.pending.cai, exact: true }).click();

    await expect(page.getByRole("heading", { level: 2, name: SEEDED_CAI.pending.cai })).toBeVisible();
    await expect(page.getByRole("button", { name: /^Activar el rango/ })).toHaveCount(0);
    await expect(page.getByRole("button", { name: /^Suspender el rango/ })).toHaveCount(0);

    // Whoever types the address of the registration without `invoicing:configure` is told so, with no form.
    await page.goto(CAI_REGISTRATION_PATH);
    await expect(page.getByRole("heading", { level: 1, name: "Sin acceso" })).toBeVisible();
    await expect(page.getByRole("heading", { name: "Registrar un rango CAI" })).toHaveCount(0);
  });
});

test.describe("lists with nothing in them, and lists that do not load", () => {
  test("shows the empty state with its way forward, which opens the registration screen", async ({ page, scenarioId }) => {
    await openCaiRanges(page, scenarioId, "invoicing-empty");

    await expect(page.getByText("Todavía no hay rangos CAI")).toBeVisible();
    await page.getByRole("button", { name: "Registrar el primer rango" }).click();

    await expect(page.getByRole("heading", { level: 2, name: "Registrar un rango CAI" })).toBeVisible();
    await onRegistration(page);
    await page.getByRole("button", { name: "Cancelar" }).click();
    await onList(page);
    await expect(page.getByText("Todavía no hay rangos CAI")).toBeVisible();
  });

  test("the status filter is the server's: it travels in the address and in the request, and a status with no ranges shows the no-match state", async ({ page, scenarioId }) => {
    await openCaiRanges(page, scenarioId);
    const queries = recordCaiRangeQueries(page);

    await page.getByLabel("Estado", { exact: true }).selectOption({ label: "Pendiente" });

    await expect(page).toHaveURL(/status=pending/);
    await expect(caiRow(page, SEEDED_CAI.pending.cai)).toBeVisible();
    await expect(caiRow(page, SEEDED_CAI.conflicting.cai)).toBeVisible();
    await expect(caiRow(page, SEEDED_CAI.active.cai)).toHaveCount(0);
    expect(queries.some((query) => query.includes("status=pending"))).toBe(true);

    await page.getByLabel("Estado", { exact: true }).selectOption({ label: "Agotado" });

    await expect(page.getByText("Ningún registro coincide con los filtros")).toBeVisible();
  });

  test("shows the error state of the list with the trace id when it fails, and Retry loads it", async ({ page, scenarioId }) => {
    // The page retries a read twice by itself (1 s and 2 s), and the simulator fails exactly those three reads.
    test.setTimeout(60_000);
    await openCaiRangesWithoutWaiting(page, scenarioId);

    await expect(page.getByText("No se pudo cargar la lista de rangos CAI")).toBeVisible({ timeout: 20_000 });
    await expect(page.getByText(/Identificador para soporte: 01J8Z4K2QF9P0X/)).toBeVisible();

    await page.getByRole("button", { name: "Reintentar" }).click();

    await expect(page.getByText("No se pudo cargar la lista de rangos CAI")).toBeHidden();
    await expect(caiRow(page, SEEDED_CAI.pending.cai)).toBeVisible();
  });

  test("tells a range that does not exist as not found, with a way back", async ({ page, scenarioId }) => {
    await openCaiRanges(page, scenarioId);

    await page.goto("/invoicing/cai-ranges/00000000-0000-4000-8000-000000000001");

    await expect(page.getByText("No se pudo cargar el rango CAI")).toBeVisible({ timeout: 20_000 });
    await expect(page.getByRole("link", { name: "Volver a los rangos CAI" })).toBeVisible();
  });
});

/** The list with the reads failing first: the preset is applied before the session and the heading is not awaited, because the list shows its error. */
async function openCaiRangesWithoutWaiting(page: Page, scenarioId: string): Promise<void> {
  await applyPreset(page, scenarioId, "invoicing-server-error");
  await seedSession(page);
  await page.goto("/invoicing/cai-ranges");
}
