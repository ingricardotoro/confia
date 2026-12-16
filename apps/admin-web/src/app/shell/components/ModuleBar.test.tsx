import { fireEvent, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { setViewport } from "../../../test/viewport.ts";
import { ModuleBar, type ModuleBarProps } from "./ModuleBar.tsx";

// States. AW57, AW58: the bar rendered with props alone: no router, no request. Loading and error are the container's (the
// session read happens before any shell is drawn). Empty: no items, as on the launcher or on a path outside every module, where
// the bar keeps Home, the product name and the account. Success: a module with a link and menus, wide and narrow.
const ITEMS: ModuleBarProps["items"] = [
  { kind: "link", id: "payments-register", label: "Cobrar", href: "/payments/register" },
  {
    kind: "group",
    id: "cashbox",
    label: "Caja",
    links: [
      { id: "cashbox", label: "Mi caja", href: "/cashbox" },
      { id: "cashbox-sessions", label: "Sesiones de caja", href: "/cashbox/sessions" },
    ],
  },
  {
    kind: "group",
    id: "payments",
    label: "Pagos",
    links: [
      { id: "payments", label: "Pagos", href: "/payments" },
      { id: "payments-reversals", label: "Reversos de pago", href: "/payments/reversals" },
    ],
  },
];

function renderBar(props: Partial<ModuleBarProps> = {}) {
  return renderWithAdminI18n(
    <ModuleBar
      homeLabel="Inicio"
      homeHref="/"
      homeCurrent={false}
      contextLabel="Caja y pagos"
      navigationLabel="Navegación principal"
      accountLabel="Su cuenta"
      items={ITEMS}
      currentId="payments"
      onNavigate={vi.fn()}
      compactMenuLabels={{ open: "Menú", close: "Cerrar menú" }}
      account={<button type="button">Cerrar sesión</button>}
      {...props}
    />,
  );
}

const main = () => screen.getByRole("navigation", { name: "Navegación principal" });

describe("ModuleBar, wide", () => {
  it("AW57: is a banner whose one main navigation holds Home, the module name and the items of the module", () => {
    renderBar();

    const header = screen.getByRole("banner");
    expect(within(header).getAllByRole("navigation", { name: "Navegación principal" })).toHaveLength(1);
    expect(within(main()).getByRole("link", { name: "Inicio" })).toHaveAttribute("href", "/");
    expect(within(main()).getByText("Caja y pagos")).toBeVisible();
    expect(within(main()).getByRole("link", { name: "Cobrar" })).toBeVisible();
    expect(within(main()).getByRole("button", { name: "Caja", expanded: false })).toBeVisible();
    expect(within(header).getByRole("group", { name: "Su cuenta" })).toBeVisible();
    expect(within(main()).queryByRole("button", { name: "Cerrar sesión" })).not.toBeInTheDocument();
  });

  it("marks Home as the current page on the launcher, and no module item", () => {
    renderBar({ homeCurrent: true, contextLabel: "CONFIA", items: [], currentId: undefined });

    expect(screen.getByRole("link", { name: "Inicio" })).toHaveAttribute("aria-current", "page");
  });

  it("empty: with no items it keeps Home, the product name and the account, and draws no second navigation", () => {
    renderBar({ contextLabel: "CONFIA", items: [], currentId: undefined });

    expect(screen.getAllByRole("navigation")).toHaveLength(1);
    expect(screen.queryByRole("button", { name: "Menú" })).not.toBeInTheDocument();
    expect(screen.getByText("CONFIA")).toBeVisible();
    expect(screen.getByRole("button", { name: "Cerrar sesión" })).toBeVisible();
  });

  it("marks the current page inside a menu with aria-current, and the menu that holds it", async () => {
    const user = userEvent.setup();
    renderBar();

    const trigger = screen.getByRole("button", { name: "Pagos" });
    expect(trigger).toHaveAttribute("aria-current", "true");
    await user.click(trigger);
    expect(screen.getByRole("link", { name: "Pagos" })).toHaveAttribute("aria-current", "page");
    expect(screen.getByRole("link", { name: "Reversos de pago" })).not.toHaveAttribute("aria-current");
  });

  it("navigates in place on a plain click, and leaves a modified click to the browser", async () => {
    const user = userEvent.setup();
    const onNavigate = vi.fn();
    renderBar({ onNavigate });

    await user.click(screen.getByRole("link", { name: "Cobrar" }));
    expect(onNavigate).toHaveBeenCalledExactlyOnceWith("/payments/register");
    fireEvent.click(screen.getByRole("link", { name: "Inicio" }), { ctrlKey: true });
    expect(onNavigate).toHaveBeenCalledTimes(1);
    await user.click(screen.getByRole("link", { name: "Inicio" }));
    expect(onNavigate).toHaveBeenLastCalledWith("/");
  });

  it("opens a menu from the keyboard, lists links and closes on Escape returning the focus to the trigger", async () => {
    const user = userEvent.setup();
    renderBar();

    const trigger = screen.getByRole("button", { name: "Caja" });
    trigger.focus();
    await user.keyboard("{ArrowDown}");
    expect(trigger).toHaveAttribute("aria-expanded", "true");
    expect(screen.getByRole("link", { name: "Mi caja" })).toHaveFocus();
    await user.keyboard("{Escape}");
    expect(trigger).toHaveAttribute("aria-expanded", "false");
    expect(trigger).toHaveFocus();
  });

  it("tab order: Home, the items, the account", async () => {
    const user = userEvent.setup();
    renderBar();

    await user.tab();
    expect(screen.getByRole("link", { name: "Inicio" })).toHaveFocus();
    await user.tab();
    expect(screen.getByRole("link", { name: "Cobrar" })).toHaveFocus();
    await user.tab();
    expect(screen.getByRole("button", { name: "Caja" })).toHaveFocus();
    await user.tab();
    expect(screen.getByRole("button", { name: "Pagos" })).toHaveFocus();
    await user.tab();
    expect(screen.getByRole("button", { name: "Cerrar sesión" })).toHaveFocus();
  });
});

describe("ModuleBar, narrow", () => {
  it("AW57: below 1024 px the items fold into a Menu disclosure that is closed at first", () => {
    setViewport(800);
    renderBar();

    const toggle = screen.getByRole("button", { name: "Menú", expanded: false });
    expect(toggle).toBeVisible();
    expect(screen.queryByRole("link", { name: "Cobrar" })).not.toBeInTheDocument();
    expect(within(main()).getByRole("link", { name: "Inicio" })).toBeVisible();
    // From 640 px the account stays in the bar.
    expect(screen.getByRole("group", { name: "Su cuenta" })).toBeVisible();
  });

  it("opens a panel inside the navigation: links in 44 px rows and one section per menu, current page marked", async () => {
    setViewport(800);
    const user = userEvent.setup();
    renderBar();

    const toggle = screen.getByRole("button", { name: "Menú" });
    await user.click(toggle);

    expect(screen.getByRole("button", { name: "Cerrar menú", expanded: true })).toHaveAttribute("aria-controls");
    const panel = document.getElementById(toggle.getAttribute("aria-controls") ?? "") as HTMLElement;
    expect(main()).toContainElement(panel);
    expect(within(panel).getByRole("link", { name: "Cobrar" })).toBeVisible();
    expect(within(panel).getByRole("list", { name: "Caja" })).toBeVisible();
    expect(within(panel).getByRole("list", { name: "Pagos" })).toBeVisible();
    expect(within(panel).getByRole("link", { name: "Pagos" })).toHaveAttribute("aria-current", "page");
    expect(within(panel).getByRole("link", { name: "Mi caja" })).toHaveClass("min-h-11");
    expect(within(panel).queryByRole("button", { name: "Caja" })).not.toBeInTheDocument();
  });

  it("closes on Escape returning the focus to the toggle, and on a navigation", async () => {
    setViewport(800);
    const user = userEvent.setup();
    const onNavigate = vi.fn();
    renderBar({ onNavigate });

    await user.click(screen.getByRole("button", { name: "Menú" }));
    await user.keyboard("{Escape}");
    expect(screen.getByRole("button", { name: "Menú", expanded: false })).toHaveFocus();

    await user.click(screen.getByRole("button", { name: "Menú" }));
    await user.click(screen.getByRole("link", { name: "Sesiones de caja" }));
    expect(onNavigate).toHaveBeenCalledExactlyOnceWith("/cashbox/sessions");
    expect(screen.getByRole("button", { name: "Menú", expanded: false })).toBeVisible();
  });

  it("below 640 px the account moves to the end of the open panel", async () => {
    setViewport(500);
    const user = userEvent.setup();
    renderBar();

    expect(screen.queryByRole("button", { name: "Cerrar sesión" })).not.toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Menú" }));
    expect(within(main()).getByRole("button", { name: "Cerrar sesión" })).toBeVisible();
  });

  it("empty: with no items the narrow bar has no Menu and keeps the account even below 640 px", () => {
    setViewport(500);
    renderBar({ contextLabel: "CONFIA", items: [], currentId: undefined });

    expect(screen.queryByRole("button", { name: "Menú" })).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Cerrar sesión" })).toBeVisible();
  });
});
