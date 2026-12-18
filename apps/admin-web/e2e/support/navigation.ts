import { expect, type Locator, type Page } from "@playwright/test";

/**
 * The shell is a launcher at "/" and, inside each module, a bar whose menus open on hover (docs/cortes/admin-web-app-launcher.md).
 * These helpers move through it the way a person does, always by click and never by hover, so the journeys do not depend on a timer.
 * Every name is matched exactly: the module "Caja y pagos" must not answer to "Pagos", nor the menu "Pagos" to the link "Pagos".
 */
const MAIN = "Navegación principal";
const MODULES = "Módulos";

interface Place {
  readonly module: string;
  /** The menu of the bar that holds the entry, when it has one. A menu left with one visible entry is a plain link. */
  readonly group?: string;
}

/** Where each entry of the bars sits (apps/admin-web/src/app/navigation-modules.ts), by its visible label. */
const PLACES: Readonly<Record<string, Place>> = {
  Estudiantes: { module: "Comunidad educativa" },
  Matrículas: { module: "Comunidad educativa" },
  Encargados: { module: "Comunidad educativa" },
  Importaciones: { module: "Comunidad educativa" },
  Cobros: { module: "Cargos" },
  "Generación de cargos": { module: "Cargos" },
  "Estado de cuenta": { module: "Cargos", group: "Consultas" },
  "Cargos del estudiante": { module: "Cargos", group: "Consultas" },
  "Integridad de cargos": { module: "Cargos", group: "Consultas" },
  "Cargos manuales": { module: "Cargos", group: "Correcciones" },
  Ajustes: { module: "Cargos", group: "Correcciones" },
  Cobrar: { module: "Caja y pagos" },
  "Mi caja": { module: "Caja y pagos", group: "Caja" },
  "Sesiones de caja": { module: "Caja y pagos", group: "Caja" },
  Pagos: { module: "Caja y pagos", group: "Pagos" },
  "Reversos de pago": { module: "Caja y pagos", group: "Pagos" },
  Becas: { module: "Becas y descuentos", group: "Becas" },
  Otorgamientos: { module: "Becas y descuentos", group: "Becas" },
  Descuentos: { module: "Becas y descuentos", group: "Descuentos" },
  "Asignaciones de convenio": { module: "Becas y descuentos", group: "Descuentos" },
  "Simulador de cargos": { module: "Becas y descuentos" },
  "Estructura académica": { module: "Configuración" },
  Catálogo: { module: "Configuración" },
  "Plan de cuentas": { module: "Configuración" },
};

const mainNavigation = (page: Page): Locator => page.getByRole("navigation", { name: MAIN });

/** Goes to the launcher and opens a module by its tile, unless the bar already shows that module. */
export async function enterModule(page: Page, module: string): Promise<void> {
  const navigation = mainNavigation(page);
  // Wait for the bar to be drawn: "Inicio" is a plain link, visible whatever the menus do.
  const home = navigation.getByRole("link", { name: "Inicio", exact: true });
  await home.waitFor();
  // The bar names the module it shows; on the launcher it names the product.
  if (await navigation.getByText(module, { exact: true }).isVisible()) return;
  if (!(await page.getByRole("heading", { level: 1, name: "Inicio", exact: true }).isVisible())) await home.click();
  await page.getByRole("navigation", { name: MODULES }).getByRole("link", { name: module, exact: true }).click();
  await navigation.getByText(module, { exact: true }).waitFor();
}

/** Opens a menu of the bar by a click, unless it is open already or the module draws no such menu (one entry left is a link). */
export async function openGroup(page: Page, name: string): Promise<void> {
  const trigger = mainNavigation(page).getByRole("button", { name, exact: true });
  if ((await trigger.count()) === 0) return;
  if ((await trigger.getAttribute("aria-expanded")) !== "true") await trigger.click();
  await page.getByRole("list", { name, exact: true }).waitFor();
}

/** Brings an entry of the bar into view: its module, then its menu. Returns the link, which a role without access does not have. */
export async function revealNavigationLink(page: Page, name: string): Promise<Locator> {
  const place = PLACES[name];
  if (place === undefined) throw new Error(`No place is known for the navigation entry "${name}"; add it to PLACES.`);
  await enterModule(page, place.module);
  const link = mainNavigation(page).getByRole("link", { name, exact: true });
  if (place.group !== undefined && !(await link.isVisible())) await openGroup(page, place.group);
  return link;
}

/**
 * Clicks an entry of the main navigation, going to its module and opening its menu first when that is needed. The pointer is then
 * moved off the bar and every menu is left closed: a pointer resting on a trigger opens its menu after a delay, and a panel opening
 * over the page would land in the middle of whatever the journey checks next, such as an accessibility scan.
 */
export async function clickNavigationLink(page: Page, name: string): Promise<void> {
  await (await revealNavigationLink(page, name)).click();
  const height = page.viewportSize()?.height ?? 720;
  await page.mouse.move(0, height - 1);
  await expect(mainNavigation(page).getByRole("button", { expanded: true })).toHaveCount(0);
}
