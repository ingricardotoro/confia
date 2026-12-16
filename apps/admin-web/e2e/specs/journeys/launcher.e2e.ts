import { enterModule } from "../../support/navigation.ts";
import { applyPreset, test } from "../../support/organization.ts";
import { expect, seedSession } from "../../support/scenario.ts";

// The shell of the panel: a launcher at "/" with one tile per module the session can open, and, inside a module, a bar whose menus
// open on hover (docs/cortes/admin-web-app-launcher.md sections 4 and 5). Against the simulated API.
const MODULES = { name: "Módulos" };
const MAIN = { name: "Navegación principal" };

test.describe("the launcher and the module bar", { annotation: { type: "api", description: "simulated; not the real stack" } }, () => {
  test("a menu of the bar opens when the pointer rests on it and closes with Escape", async ({ page }) => {
    await seedSession(page);
    await enterModule(page, "Cargos");

    const menu = page.getByRole("navigation", MAIN).getByRole("button", { name: "Consultas", exact: true });
    const link = page.getByRole("link", { name: "Estado de cuenta", exact: true });
    await expect(menu).toHaveAttribute("aria-expanded", "false");
    await expect(link).toHaveCount(0);

    // Hover only: no click, no key. The menu opens after the intent delay, which the assertion waits for.
    await menu.hover();
    await expect(menu).toHaveAttribute("aria-expanded", "true");
    await expect(link).toBeVisible();

    await page.keyboard.press("Escape");
    await expect(menu).toHaveAttribute("aria-expanded", "false");
    await expect(link).toHaveCount(0);
  });

  test("the launcher offers a role only the modules it can open", async ({ page, scenarioId }) => {
    // The cashier lists the cashbox, the charges and the students, and nothing of the configuration.
    await applyPreset(page, scenarioId, "role-cashier");
    await seedSession(page);

    await expect(page.getByRole("heading", { level: 1, name: "Inicio", exact: true })).toBeVisible();
    const tiles = page.getByRole("navigation", MODULES);
    await expect(tiles.getByRole("link", { name: "Caja y pagos", exact: true })).toBeVisible();
    await expect(tiles.getByRole("link", { name: "Cargos", exact: true })).toBeVisible();
    await expect(tiles.getByRole("link", { name: "Comunidad educativa", exact: true })).toBeVisible();
    await expect(tiles.getByRole("link", { name: "Configuración", exact: true })).toHaveCount(0);
  });

  test("the launcher offers the administrator every module", async ({ page, scenarioId }) => {
    await applyPreset(page, scenarioId, "role-administrator");
    await seedSession(page);

    const tiles = page.getByRole("navigation", MODULES);
    for (const module of ["Comunidad educativa", "Cargos", "Caja y pagos", "Becas y descuentos", "Configuración"]) {
      await expect(tiles.getByRole("link", { name: module, exact: true })).toBeVisible();
    }
  });
});
