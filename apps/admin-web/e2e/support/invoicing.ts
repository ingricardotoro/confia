import type { Page, Request } from "@playwright/test";
import { enterModule } from "./navigation.ts";
import { applyPreset, bodyRows, dialog, field, resultNotice, SAVE_TIMEOUT, test } from "./organization.ts";
import { expect, seedSession } from "./scenario.ts";

export { applyPreset, bodyRows, dialog, field, resultNotice, SAVE_TIMEOUT, test };

/** The path of the CAI ranges (invoicing-cai-ranges cut), and of the registration screen below it. */
export const CAI_RANGES_PATH = "/invoicing/cai-ranges";
export const CAI_REGISTRATION_PATH = `${CAI_RANGES_PATH}/new`;

/** The address of the detail of a range, which a registration that the server accepts opens. */
export const CAI_DETAIL_URL = new RegExp(`${CAI_RANGES_PATH}/[0-9a-f-]{36}$`);

/** The seeded ranges the journeys name, with the CAI each one shows (fictitious values, see `mock-api/invoicing-seed.ts`). */
export const SEEDED_CAI = {
  /** Pending, registered by another account: the person activates it. */
  pending: { id: "00000000-0000-4000-8000-0000000b0001", cai: "A1B2C3-D4E5F6" },
  /** Active at 70 %, 102 days to its deadline. */
  active: { id: "00000000-0000-4000-8000-0000000b0002", cai: "G7H8J9-K1L2M3" },
  /** Active at 95 % with 12 days to its deadline: a critical alert. */
  critical: { id: "00000000-0000-4000-8000-0000000b0003", cai: "N4P5Q6-R7S8T9" },
  /** Suspended, with its reason. */
  suspended: { id: "00000000-0000-4000-8000-0000000b0004", cai: "U1V2W3-X4Y5Z6" },
  /** Past its deadline: shown expired. */
  expired: { id: "00000000-0000-4000-8000-0000000b0005", cai: "B9C8D7-E6F5A4" },
  /** Pending, with the same establishment, emission point and document type as the active one: activating it is refused. */
  conflicting: { id: "00000000-0000-4000-8000-0000000b0006", cai: "J2K3L4-M5N6P7" },
} as const;

/** Opens the CAI ranges the way a person does: the module Configuración and its entry «Rangos CAI», with a preset already applied when one is given. */
export async function openCaiRanges(page: Page, scenarioId: string, preset?: string): Promise<void> {
  if (preset !== undefined) await applyPreset(page, scenarioId, preset);
  await seedSession(page);
  await enterModule(page, "Configuración");
  await page.getByRole("navigation", { name: "Navegación principal" }).getByRole("link", { name: "Rangos CAI", exact: true }).click();
  await expect(page).toHaveURL(/\/invoicing\/cai-ranges$/);
  await expect(page.getByRole("heading", { level: 1, name: "Facturación" })).toBeVisible();
  await expect(page.getByRole("heading", { level: 2, name: "Rangos CAI" })).toBeVisible();
}

/** Opens the detail of a seeded range by its address, with a preset already applied when one is given. */
export async function openCaiRangeDetail(page: Page, scenarioId: string, range: { id: string; cai: string }, preset?: string): Promise<void> {
  if (preset !== undefined) await applyPreset(page, scenarioId, preset);
  await seedSession(page);
  await page.goto(`${CAI_RANGES_PATH}/${range.id}`);
  await expect(page.getByRole("heading", { level: 2, name: range.cai })).toBeVisible({ timeout: 20_000 });
}

/** The row of the table of ranges that shows a CAI. */
export const caiRow = (page: Page, cai: string) => page.getByRole("row", { name: new RegExp(cai) });

/** What the person types to register a range: the document type is the label of its option. */
export interface CaiRegistration {
  readonly cai: string;
  readonly documentType?: string;
  readonly establishmentCode: string;
  readonly emissionPointCode: string;
  readonly rangeFrom: string;
  readonly rangeTo: string;
  readonly authorizedOn: string;
  readonly issuanceDeadline: string;
}

/** A field of the registration screen, by its label. The screen is a page, not a dialog, so it is searched in the whole page. */
export const registrationField = (page: Page, label: string) => page.getByLabel(new RegExp(`^${label}`));

/** Opens the registration screen from the list (the link «Registrar rango») and types what the SAR authorized. It does not send it. */
export async function fillCaiRegistration(page: Page, values: CaiRegistration): Promise<void> {
  await page.getByRole("link", { name: "Registrar rango" }).click();
  await expect(page).toHaveURL(new RegExp(`${CAI_REGISTRATION_PATH}$`));
  await expect(page.getByRole("heading", { level: 2, name: "Registrar un rango CAI" })).toBeVisible();
  await registrationField(page, "CAI").fill(values.cai);
  if (values.documentType !== undefined) await registrationField(page, "Tipo de documento").selectOption({ label: values.documentType });
  await registrationField(page, "Código del establecimiento").fill(values.establishmentCode);
  await registrationField(page, "Código del punto de emisión").fill(values.emissionPointCode);
  await registrationField(page, "Primer número autorizado").fill(values.rangeFrom);
  await registrationField(page, "Último número autorizado").fill(values.rangeTo);
  await registrationField(page, "Fecha de autorización").fill(values.authorizedOn);
  await registrationField(page, "Fecha límite de emisión").fill(values.issuanceDeadline);
}

/** The button that sends the registration form. */
export const registerSubmit = (page: Page) => page.getByRole("button", { name: "Registrar", exact: true });

/** The alert of the registration screen: a refusal the fields do not explain. */
export const registrationAlert = (page: Page) => page.getByRole("region", { name: "Registrar un rango CAI" }).getByRole("alert");

/** The query of the requests the page makes to the list of ranges, decoded, so `status=pending` reads as it was sent. */
export function recordCaiRangeQueries(page: Page): string[] {
  const seen: string[] = [];
  page.on("request", (request: Request) => {
    const url = new URL(request.url());
    if (request.method() === "GET" && url.pathname === "/api/v1/invoicing/cai-ranges") seen.push(decodeURIComponent(url.search));
  });
  return seen;
}

/** The writes of the scenario below the CAI ranges, from what the simulator recorded. */
export const caiWrites = (calls: readonly { method: string; path: string }[]) => calls.filter((call) => call.method === "POST" && call.path.startsWith("/api/v1/invoicing/cai-ranges"));
