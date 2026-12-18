import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { Wallet } from "lucide-react";
import { describe, expect, it, vi } from "vitest";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { AppLauncher, type AppLauncherProps } from "./AppLauncher.tsx";

// States. AW57, AW58: the launcher rendered with props alone. Loading and error are the container's: the permissions come with the
// session, so the shell reads them before it draws the page. Empty: no module, one explanation and no tiles. Success: the tiles.
const MODULES: AppLauncherProps["modules"] = [
  { id: "community", label: "Comunidad educativa", href: "/students", icon: <Wallet />, accent: "sapphire" },
  { id: "cash", label: "Caja y pagos", href: "/payments/register", icon: <Wallet />, accent: "teal" },
];

function renderLauncher(props: Partial<AppLauncherProps> = {}) {
  return renderWithAdminI18n(
    <AppLauncher
      title="Inicio"
      description="Elija un módulo para empezar."
      navigationLabel="Módulos"
      modules={MODULES}
      onNavigate={vi.fn()}
      empty={{ title: "Aún no tiene módulos disponibles", description: "Pida acceso." }}
      {...props}
    />,
  );
}

describe("AppLauncher", () => {
  it("AW57: has the page heading and a navigation named Modules with one link per module", () => {
    renderLauncher();

    expect(screen.getByRole("heading", { level: 1, name: "Inicio" })).toBeVisible();
    expect(screen.getByText("Elija un módulo para empezar.")).toBeVisible();
    const modules = screen.getByRole("navigation", { name: "Módulos" });
    expect(within(modules).getAllByRole("link").map((link) => [link.textContent, link.getAttribute("href")])).toEqual([
      ["Comunidad educativa", "/students"],
      ["Caja y pagos", "/payments/register"],
    ]);
  });

  it("draws each module as a large tile in its own accent color", () => {
    renderLauncher();

    // The icon box is drawn just before the label, inside the link of the tile.
    const box = (name: string) => screen.getByText(name).previousElementSibling;
    expect(box("Comunidad educativa")).toHaveClass("size-20", "bg-launcher-accent-sapphire");
    expect(box("Caja y pagos")).toHaveClass("size-20", "bg-launcher-accent-teal");
  });

  it("navigates in place on a plain click, once", async () => {
    const user = userEvent.setup();
    const onNavigate = vi.fn();
    renderLauncher({ onNavigate });

    await user.click(screen.getByRole("link", { name: "Caja y pagos" }));

    expect(onNavigate).toHaveBeenCalledExactlyOnceWith("/payments/register");
  });

  it("is reachable by keyboard in reading order, Enter opening a module", async () => {
    const user = userEvent.setup();
    const onNavigate = vi.fn();
    renderLauncher({ onNavigate });

    await user.tab();
    expect(screen.getByRole("link", { name: "Comunidad educativa" })).toHaveFocus();
    await user.tab();
    await user.keyboard("{Enter}");
    expect(onNavigate).toHaveBeenCalledExactlyOnceWith("/payments/register");
  });

  it("empty: explains that the account has no module and draws no navigation", () => {
    renderLauncher({ modules: [] });

    expect(screen.getByText("Aún no tiene módulos disponibles")).toBeVisible();
    expect(screen.getByText("Pida acceso.")).toBeVisible();
    expect(screen.queryByRole("navigation")).not.toBeInTheDocument();
    expect(screen.getByRole("heading", { level: 1, name: "Inicio" })).toBeVisible();
  });
});
