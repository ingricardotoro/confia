import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";
import { authenticatedSession, currentSession, organizationPage } from "../../test/contract-responses.ts";
import { installMswServer, route } from "../../test/msw-server.ts";
import { renderApp } from "../../test/render-app.tsx";

// The signed in shell over the whole app and the test server: the launcher offers the modules the features register, the bar of a
// module lists its entries, the current page is announced, and the pages render inside the outlet.
installMswServer();

const SESSIONS = "/api/v1/auth/sessions";
const TIMEOUT = { timeout: 10_000 };

function openAt(path: string) {
  route("post", `${SESSIONS}/refresh`, authenticatedSession());
  route("get", `${SESSIONS}/current`, currentSession());
  // The academic structure opens on its first view, which lists the years.
  route("get", "/api/v1/organization/academic-years", organizationPage("academic-years", []));
  return renderApp({ path, readCsrf: () => "csrf-value-A" });
}

const linksOf = (element: HTMLElement) => within(element).getAllByRole("link").map((link) => link.textContent);

describe("the signed in shell", () => {
  it("draws the launcher on Home: the bar without a module, the six modules as tiles and the page inside main", { timeout: 20_000 }, async () => {
    openAt("/");

    const nav = await screen.findByRole("navigation", { name: "Navegación principal" }, TIMEOUT);
    // On Home the bar has no module: Home, the product name and the account.
    expect(linksOf(nav)).toEqual(["Inicio"]);
    expect(within(nav).getByRole("link", { name: "Inicio" })).toHaveAttribute("aria-current", "page");
    expect(within(nav).getByText("CONFIA")).toBeVisible();
    expect(within(screen.getByRole("banner")).getByRole("button", { name: "Cerrar sesión" })).toBeVisible();

    const main = screen.getByRole("main");
    expect(within(main).getByRole("heading", { level: 1, name: "Inicio" })).toBeVisible();
    expect(linksOf(within(main).getByRole("navigation", { name: "Módulos" }))).toEqual([
      "Comunidad educativa",
      "Cargos",
      "Caja y pagos",
      "Becas y descuentos",
      "Configuración",
      "Reportes",
    ]);
    expect(screen.getAllByRole("main")).toHaveLength(1);
    // One landmark with that name, and no list of twenty five entries anywhere.
    expect(screen.getAllByRole("navigation", { name: "Navegación principal" })).toHaveLength(1);
  });

  it("opens each module on its first entry", { timeout: 20_000 }, async () => {
    openAt("/");

    const modules = await screen.findByRole("navigation", { name: "Módulos" }, TIMEOUT);
    const hrefs = Object.fromEntries(within(modules).getAllByRole("link").map((link) => [link.textContent, link.getAttribute("href")]));
    expect(hrefs).toEqual({
      "Comunidad educativa": "/students",
      Cargos: "/charges/plans",
      "Caja y pagos": "/payments/register",
      "Becas y descuentos": "/scholarships/list",
      Configuración: "/organization",
      Reportes: "/reports/sequence-continuity",
    });
  });

  it("draws the bar of the module of the current page, with its entries in order and the current one marked", { timeout: 20_000 }, async () => {
    openAt("/organization");

    await screen.findByRole("heading", { level: 1, name: "Estructura académica" }, TIMEOUT);
    const nav = screen.getByRole("navigation", { name: "Navegación principal" });
    expect(within(nav).getByText("Configuración", { selector: "span span" })).toBeVisible();
    expect(linksOf(nav)).toEqual(["Inicio", "Estructura académica", "Catálogo", "Plan de cuentas", "Rangos CAI"]);
    expect(within(nav).getByRole("link", { name: "Estructura académica" })).toHaveAttribute("aria-current", "page");
    expect(within(nav).getByRole("link", { name: "Inicio" })).not.toHaveAttribute("aria-current");
    // The launcher is not drawn on a module page.
    expect(screen.queryByRole("navigation", { name: "Módulos" })).not.toBeInTheDocument();
  });

  it("goes from Home to a module by keyboard, moving aria-current and the heading focus", { timeout: 20_000 }, async () => {
    const user = userEvent.setup();
    const { router } = openAt("/");
    await screen.findByRole("navigation", { name: "Navegación principal" }, TIMEOUT);

    // The page heading holds the focus on arrival. A person who starts from the top of the page meets the skip link,
    // Home, the account and then the tiles in reading order.
    (document.activeElement as HTMLElement).blur();
    await user.tab();
    expect(screen.getByRole("link", { name: "Saltar al contenido" })).toHaveFocus();
    await user.tab();
    expect(screen.getByRole("link", { name: "Inicio" })).toHaveFocus();
    await user.tab();
    expect(screen.getByRole("button", { name: "Cerrar sesión" })).toHaveFocus();
    for (const name of ["Comunidad educativa", "Cargos", "Caja y pagos", "Becas y descuentos", "Configuración"]) {
      await user.tab();
      expect(screen.getByRole("link", { name })).toHaveFocus();
    }
    await user.keyboard("{Enter}");

    const heading = await screen.findByRole("heading", { level: 1, name: "Estructura académica" });
    // `/organization` alone leads to its first view.
    await waitFor(() => {
      expect(router.state.location.pathname).toBe("/organization/academic-years");
    });
    const nav = screen.getByRole("navigation", { name: "Navegación principal" });
    expect(within(nav).getByRole("link", { name: "Estructura académica" })).toHaveAttribute("aria-current", "page");
    expect(within(nav).getByRole("link", { name: "Inicio" })).not.toHaveAttribute("aria-current");
    await waitFor(() => {
      expect(heading).toHaveFocus();
    });
    expect(document.title).toBe("Estructura académica");
    expect(screen.getAllByRole("heading", { level: 1 })).toHaveLength(1);
  });

  it("goes back to the launcher with Home", { timeout: 20_000 }, async () => {
    const user = userEvent.setup();
    const { router } = openAt("/organization");
    await screen.findByRole("heading", { level: 1, name: "Estructura académica" }, TIMEOUT);

    await user.click(screen.getByRole("link", { name: "Inicio" }));

    await waitFor(() => {
      expect(router.state.location.pathname).toBe("/");
    });
    expect(await screen.findByRole("heading", { level: 1, name: "Inicio" }, TIMEOUT)).toBeVisible();
  });

  it("keeps the module of a path below an entry", { timeout: 20_000 }, async () => {
    openAt("/organization/academic-years");

    await screen.findByRole("heading", { level: 1, name: "Estructura académica" }, TIMEOUT);
    expect(linksOf(screen.getByRole("navigation", { name: "Navegación principal" }))).toContain("Catálogo");
  });

  it("does not use the browser storage for the navigation any more", { timeout: 20_000 }, async () => {
    window.localStorage.clear();
    openAt("/");
    await screen.findByRole("navigation", { name: "Módulos" }, TIMEOUT);

    expect(window.localStorage.getItem("confia.admin.sidebar.collapsed")).toBeNull();
    expect(window.localStorage).toHaveLength(0);
  });

  it("leads to sign in, with no shell, when there is no session", async () => {
    const { router } = renderApp({ path: "/organization" });

    expect(await screen.findByRole("heading", { level: 1, name: "Iniciar sesión" })).toBeVisible();
    expect(router.state.location.pathname).toBe("/iniciar-sesion");
    expect(screen.queryByRole("navigation", { name: "Navegación principal" })).not.toBeInTheDocument();
  });
});
