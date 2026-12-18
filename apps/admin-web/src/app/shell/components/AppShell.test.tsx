import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { AppShell, type AppShellProps } from "./AppShell.tsx";

// States. AW57, AW58: the frame rendered with props alone: no Query provider, no router, no request.
// Loading and error of the session read are the container's: it renders no shell until the read is
// done. Error of the sign out: "signOutFailed". Busy: "signingOut". Empty: not applicable, the frame
// lists nothing of its own (the bar can have no items, which ModuleBar's test covers). Success: the default.
function renderShell(props: Partial<AppShellProps> = {}) {
  return renderWithAdminI18n(
    <AppShell
      homeHref="/"
      homeCurrent={false}
      contextLabel="Configuración"
      items={[{ kind: "link", id: "organization", label: "Estructura académica", href: "/organization" }]}
      currentId="organization"
      onNavigate={vi.fn()}
      signingOut={false}
      signOutFailed={false}
      onSignOut={vi.fn()}
      {...props}
    >
      <h1>Página</h1>
    </AppShell>,
  );
}

describe("AppShell", () => {
  it("AW57: has a banner with the account area, the navigation, and the page inside main", () => {
    renderShell();

    expect(within(screen.getByRole("banner")).getByRole("button", { name: "Cerrar sesión" })).toBeVisible();
    expect(screen.getByRole("group", { name: "Su cuenta" })).toBeVisible();
    const nav = screen.getByRole("navigation", { name: "Navegación principal" });
    expect(within(nav).getByRole("link", { name: "Inicio" })).toBeVisible();
    expect(within(nav).getByRole("link", { name: "Estructura académica" })).toHaveAttribute("aria-current", "page");
    expect(within(screen.getByRole("main")).getByRole("heading", { level: 1, name: "Página" })).toBeVisible();
  });

  it("has no side navigation and no sidebar toggle", () => {
    renderShell();

    expect(document.getElementById("side-navigation")).toBeNull();
    expect(screen.queryByRole("button", { name: /menú lateral/i })).not.toBeInTheDocument();
  });

  it("offers a skip link as the first stop of the tab order, pointing at main", async () => {
    const user = userEvent.setup();
    renderShell();

    await user.tab();

    const skip = screen.getByRole("link", { name: "Saltar al contenido" });
    expect(skip).toHaveFocus();
    expect(skip).toHaveAttribute("href", `#${screen.getByRole("main").id}`);
  });

  it("calls the sign out once per click", async () => {
    const user = userEvent.setup();
    const onSignOut = vi.fn();
    renderShell({ onSignOut });

    await user.click(screen.getByRole("button", { name: "Cerrar sesión" }));

    expect(onSignOut).toHaveBeenCalledTimes(1);
  });

  it("while signing out the button is busy and stays enabled, and does not call again", async () => {
    const user = userEvent.setup();
    const onSignOut = vi.fn();
    renderShell({ signingOut: true, onSignOut });

    // While busy the button also carries the name of its spinner, so it is found by a part of its name.
    const button = screen.getByRole("button", { name: /Cerrar sesión/ });
    expect(button).toHaveAttribute("aria-busy", "true");
    expect(button).toBeEnabled();
    await user.click(button);

    expect(onSignOut).not.toHaveBeenCalled();
  });

  it("when the sign out failed it says so in an alert under the bar, not inside it, and offers to retry", () => {
    renderShell({ signOutFailed: true });

    const alert = screen.getByRole("alert");
    expect(alert).toHaveTextContent("No se pudo cerrar la sesión.");
    expect(screen.getByRole("banner")).not.toContainElement(alert);
    expect(screen.getByRole("button", { name: "Reintentar cierre de sesión" })).toBeVisible();
  });

  // The page must end where its content ends: a root as tall as the viewport and a main that takes the free height.
  it("keeps the page height clean: dynamic viewport root and a main that fills", () => {
    const { container } = renderShell();

    expect(container.firstElementChild).toHaveClass("flex", "min-h-dvh");
    expect(screen.getByRole("main")).toHaveClass("flex-1");
    expect(container.innerHTML).not.toContain("min-h-screen");
  });
});
