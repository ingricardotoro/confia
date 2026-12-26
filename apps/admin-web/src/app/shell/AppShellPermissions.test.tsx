import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";
import { authenticatedSession, currentSession, organizationPage } from "../../test/contract-responses.ts";
import { installMswServer, route } from "../../test/msw-server.ts";
import { renderApp } from "../../test/render-app.tsx";

// The permissions of the session over the shell: the launcher offers only the modules the session can use, the bar of a module
// lists only the entries it can use (a menu with nothing left disappears, one with a single entry is a link), and an address the
// session cannot use shows "Sin acceso" in place of the page. The panel only hides: the server decides each request again, so a
// refusal (403) keeps its own handling.
installMswServer();

const SESSIONS = "/api/v1/auth/sessions";
const TIMEOUT = { timeout: 10_000 };

function openAs(permissions: readonly string[], path: string) {
  route("post", `${SESSIONS}/refresh`, authenticatedSession());
  route("get", `${SESSIONS}/current`, currentSession({ override: { permissions: [...permissions] } }));
  route("get", "/api/v1/organization/academic-years", organizationPage("academic-years", []));
  return renderApp({ path, readCsrf: () => "csrf-value-A" });
}

const linksOf = (element: HTMLElement) => within(element).getAllByRole("link").map((link) => link.textContent);
const main = () => screen.findByRole("navigation", { name: "Navegación principal" }, TIMEOUT);

describe("the launcher with a restricted role", () => {
  it("offers only the modules the session can use, in the order of the design", { timeout: 20_000 }, async () => {
    // Reads only, and no guardians, no ledger. The simulator of charges needs charges:read, so Scholarships appears with it.
    openAs(["catalog:read", "charges:read", "students:read", "organization:read"], "/");

    const modules = await screen.findByRole("navigation", { name: "Módulos" }, TIMEOUT);
    expect(linksOf(modules)).toEqual(["Comunidad educativa", "Cargos", "Becas y descuentos", "Configuración"]);
  });

  it("opens a module on its first visible entry, so a supervisor without payments:create lands on the cashbox sessions", { timeout: 20_000 }, async () => {
    openAs(["cashbox:read", "payments:read"], "/");

    const modules = await screen.findByRole("navigation", { name: "Módulos" }, TIMEOUT);
    expect(within(modules).getByRole("link", { name: "Caja y pagos" })).toHaveAttribute("href", "/cashbox/sessions");
    expect(within(modules).queryByRole("link", { name: "Cargos" })).not.toBeInTheDocument();
  });

  it("explains that nothing is available to a session with no permission, and shows no module", { timeout: 20_000 }, async () => {
    openAs([], "/");

    expect(await screen.findByText("Aún no tiene módulos disponibles", {}, TIMEOUT)).toBeVisible();
    expect(screen.getByText(/Su cuenta no tiene permiso para ningún módulo/)).toBeVisible();
    expect(screen.queryByRole("navigation", { name: "Módulos" })).not.toBeInTheDocument();
    const nav = await main();
    expect(linksOf(nav)).toEqual(["Inicio"]);
    expect(within(screen.getByRole("banner")).getByRole("button", { name: "Cerrar sesión" })).toBeVisible();
  });
});

describe("the module bar with a restricted role", () => {
  it("lists only the entries the session can use", { timeout: 20_000 }, async () => {
    openAs(["catalog:read", "organization:read"], "/organization");

    await screen.findByRole("heading", { level: 1, name: "Estructura académica" }, TIMEOUT);
    expect(linksOf(await main())).toEqual(["Inicio", "Estructura académica", "Catálogo"]);
  });

  it("draws the menus of a module, drops an entry the session lacks and keeps the module while 'Sin acceso' shows", { timeout: 20_000 }, async () => {
    const user = userEvent.setup();
    // charges:read keeps the charges and its two menus, but not the generation of charges, which needs charges:create.
    openAs(["charges:read"], "/charges/accrual");

    expect(await screen.findByRole("heading", { level: 1, name: "Sin acceso" }, TIMEOUT)).toBeVisible();
    const nav = await main();
    expect(within(nav).getByText("Cargos", { selector: "span span" })).toBeVisible();
    expect(linksOf(nav)).toEqual(["Inicio", "Cobros"]);
    expect(within(nav).queryByRole("link", { name: "Generación de cargos" })).not.toBeInTheDocument();
    await user.click(within(nav).getByRole("button", { name: "Consultas" }));
    expect(linksOf(nav)).toEqual(["Inicio", "Cobros", "Estado de cuenta", "Cargos del estudiante", "Integridad de cargos"]);
    await user.click(within(nav).getByRole("button", { name: "Correcciones" }));
    expect(linksOf(nav)).toEqual(["Inicio", "Cobros", "Cargos manuales", "Ajustes"]);
  });

  it("shows the product name and no items on a page of a module the session cannot use", { timeout: 20_000 }, async () => {
    openAs(["students:read"], "/ledger/accounts");

    expect(await screen.findByRole("heading", { level: 1, name: "Sin acceso" }, TIMEOUT)).toBeVisible();
    const nav = await main();
    expect(linksOf(nav)).toEqual(["Inicio"]);
    expect(within(nav).getByText("CONFIA")).toBeVisible();
    expect(within(nav).queryByRole("button")).not.toBeInTheDocument();
  });
});

describe("the guard of the routes", () => {
  it("shows 'Sin acceso' instead of the page when the address needs a permission the session lacks", { timeout: 20_000 }, async () => {
    const { router } = openAs(["students:read"], "/ledger/accounts");

    expect(await screen.findByRole("heading", { level: 1, name: "Sin acceso" }, TIMEOUT)).toBeVisible();
    const page = screen.getByRole("main");
    expect(within(page).getByText(/Su rol no tiene permiso para ver esta página/)).toBeVisible();
    expect(within(page).queryByRole("heading", { name: "Plan de cuentas" })).not.toBeInTheDocument();
    expect(router.state.location.pathname).toBe("/ledger/accounts");
  });

  it("leads back to Home from 'Sin acceso'", { timeout: 20_000 }, async () => {
    const user = userEvent.setup();
    const { router } = openAs([], "/charges/plans");

    await user.click(await screen.findByRole("link", { name: "Volver al inicio" }, TIMEOUT));

    await waitFor(() => {
      expect(router.state.location.pathname).toBe("/");
    });
    expect(await screen.findByRole("heading", { level: 1, name: "Inicio" }, TIMEOUT)).toBeVisible();
  });

  it("guards the continuity report with the two permissions together: reporting:read alone shows 'Sin acceso'", { timeout: 20_000 }, async () => {
    openAs(["reporting:read", "invoicing:read"], "/reports/sequence-continuity");

    expect(await screen.findByRole("heading", { level: 1, name: "Sin acceso" }, TIMEOUT)).toBeVisible();
    expect(screen.queryByRole("heading", { name: "Continuidad de correlativos" })).not.toBeInTheDocument();
  });

  it("guards one range of the continuity report the same way, and a session without reporting:read gets 'Sin acceso' too", { timeout: 20_000 }, async () => {
    openAs(["invoicing:export"], "/reports/sequence-continuity/00000000-0000-4000-8000-000000cc0001");

    expect(await screen.findByRole("heading", { level: 1, name: "Sin acceso" }, TIMEOUT)).toBeVisible();
  });

  it("guards the page that generates charges with charges:create, though the charges can be read", { timeout: 20_000 }, async () => {
    openAs(["charges:read"], "/charges/accrual");

    expect(await screen.findByRole("heading", { level: 1, name: "Sin acceso" }, TIMEOUT)).toBeVisible();
  });
});
