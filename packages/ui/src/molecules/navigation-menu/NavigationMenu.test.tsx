import { act, fireEvent, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import type { ReactElement } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { renderWithI18n } from "../../test/render";
import { NavigationMenu, type NavigationMenuItem, type NavigationMenuProps } from "./NavigationMenu";

const ITEMS: NavigationMenuItem[] = [
  { kind: "link", id: "register", label: "Cobrar", href: "/payments/register" },
  {
    kind: "group",
    id: "cashbox",
    label: "Caja",
    links: [
      { id: "cashbox-mine", label: "Mi caja", href: "/cashbox" },
      { id: "cashbox-sessions", label: "Sesiones de caja", href: "/cashbox/sessions" },
    ],
  },
  {
    kind: "group",
    id: "payments",
    label: "Pagos",
    links: [
      { id: "payments-list", label: "Pagos", href: "/payments" },
      { id: "payments-reversals", label: "Reversos de pago", href: "/payments/reversals" },
      { id: "payments-receipts", label: "Recibos", href: "/payments/receipts" },
    ],
  },
];

function setup(props: Partial<NavigationMenuProps> = {}) {
  const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
  renderWithI18n(<NavigationMenu label="Navegación del módulo" items={ITEMS} {...props} />);
  return { user };
}

const trigger = (name: string) => screen.getByRole("button", { name });
const advance = (ms: number) => {
  act(() => {
    vi.advanceTimersByTime(ms);
  });
};
const expanded = (name: string) => trigger(name).getAttribute("aria-expanded");

// Testing Library only drains its async wrapper under fake timers when it finds a global `jest`; this
// hands it the Vitest clock so userEvent does not wait on a timer that never fires.
beforeEach(() => {
  vi.useFakeTimers();
  vi.stubGlobal("jest", { advanceTimersByTime: vi.advanceTimersByTime.bind(vi) });
});
afterEach(() => {
  vi.unstubAllGlobals();
  vi.useRealTimers();
});

describe("NavigationMenu structure", () => {
  it("is a named navigation landmark with links and disclosure buttons, never an application menu", () => {
    setup();

    const nav = screen.getByRole("navigation", { name: "Navegación del módulo" });
    expect(within(nav).getByRole("link", { name: "Cobrar" })).toHaveAttribute("href", "/payments/register");
    expect(within(nav).getByRole("button", { name: "Caja" })).toHaveAttribute("aria-expanded", "false");
    expect(within(nav).getByRole("button", { name: "Pagos" })).toHaveAttribute("aria-expanded", "false");
    expect(screen.queryByRole("menu")).not.toBeInTheDocument();
    expect(screen.queryByRole("menuitem")).not.toBeInTheDocument();
  });

  it("renders a trigger as a button that never navigates and keeps its panel out of the page until opened", () => {
    setup();

    expect(trigger("Caja")).not.toHaveAttribute("href");
    expect(trigger("Caja")).toHaveAttribute("type", "button");
    expect(screen.queryByRole("link", { name: "Mi caja" })).not.toBeInTheDocument();
  });

  it("renders nothing but the landmark when there are no items", () => {
    setup({ items: [] });

    expect(screen.getByRole("navigation", { name: "Navegación del módulo" })).toBeInTheDocument();
    expect(screen.queryByRole("button")).not.toBeInTheDocument();
    expect(screen.queryByRole("link")).not.toBeInTheDocument();
  });
});

describe("NavigationMenu hover intent", () => {
  it("opens after 150 ms with the pointer over the trigger, and not before", async () => {
    const { user } = setup();

    await user.hover(trigger("Caja"));
    advance(149);
    expect(expanded("Caja")).toBe("false");
    advance(1);

    expect(expanded("Caja")).toBe("true");
    expect(screen.getByRole("link", { name: "Mi caja" })).toBeVisible();
    expect(trigger("Caja")).toHaveAttribute("aria-controls");
  });

  it("does not open when the pointer sweeps past before the delay", async () => {
    const { user } = setup();

    await user.hover(trigger("Caja"));
    advance(100);
    await user.unhover(trigger("Caja"));
    advance(1000);

    expect(expanded("Caja")).toBe("false");
  });

  it("closes 300 ms after the pointer leaves the trigger and the panel, and not before", async () => {
    const { user } = setup();
    await user.hover(trigger("Caja"));
    advance(150);

    await user.unhover(trigger("Caja"));
    advance(299);
    expect(expanded("Caja")).toBe("true");
    advance(1);

    expect(expanded("Caja")).toBe("false");
    expect(screen.queryByRole("link", { name: "Mi caja" })).not.toBeInTheDocument();
  });

  it("cancels the closing when the pointer comes back, and keeps the panel while the pointer is on it", async () => {
    const { user } = setup();
    await user.hover(trigger("Caja"));
    advance(150);
    await user.unhover(trigger("Caja"));
    advance(200);

    await user.hover(trigger("Caja"));
    advance(2000);
    expect(expanded("Caja")).toBe("true");

    await user.hover(screen.getByRole("link", { name: "Mi caja" }));
    advance(2000);
    expect(expanded("Caja")).toBe("true");
  });

  it("opens another trigger without delay and closes the previous one", async () => {
    const { user } = setup();
    await user.hover(trigger("Caja"));
    advance(150);

    await user.hover(trigger("Pagos"));

    expect(expanded("Pagos")).toBe("true");
    expect(screen.queryByRole("button", { name: "Caja", expanded: true })).not.toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "Mi caja" })).not.toBeInTheDocument();
  });

  it("ignores touch pointers for hover, so a tap never produces a phantom hover", () => {
    setup();

    fireEvent.pointerEnter(trigger("Caja"), { pointerType: "touch" });
    advance(1000);

    expect(expanded("Caja")).toBe("false");
  });

  it("honors custom delays", async () => {
    const { user } = setup({ openDelayMs: 50, closeDelayMs: 500 });
    await user.hover(trigger("Caja"));
    advance(50);
    expect(expanded("Caja")).toBe("true");

    await user.unhover(trigger("Caja"));
    advance(499);
    expect(expanded("Caja")).toBe("true");
    advance(1);
    expect(expanded("Caja")).toBe("false");
  });
});

describe("NavigationMenu click and touch", () => {
  it("opens on a click, which is also how a tap opens it", async () => {
    const { user } = setup();

    await user.click(trigger("Caja"));

    expect(expanded("Caja")).toBe("true");
  });

  it("pins a panel opened by hover when it is clicked, and a second click closes it", async () => {
    const { user } = setup();
    await user.hover(trigger("Caja"));
    advance(150);

    await user.click(trigger("Caja"));
    expect(expanded("Caja")).toBe("true");

    await user.unhover(trigger("Caja"));
    advance(2000);
    expect(expanded("Caja")).toBe("true");

    await user.click(trigger("Caja"));
    expect(expanded("Caja")).toBe("false");
  });

  it("closes on a click outside the menu", async () => {
    const { user } = setup();
    await user.click(trigger("Caja"));

    await user.click(document.body);

    expect(expanded("Caja")).toBe("false");
  });

  it("closes the panel when one of its links is activated", async () => {
    const { user } = setup({
      renderLink: ({ href, children, ...rest }) => (
        <a
          href={href}
          {...rest}
          onClick={(event) => {
            event.preventDefault();
            rest.onClick(event);
          }}
        >
          {children}
        </a>
      ),
    });
    await user.click(trigger("Caja"));

    await user.click(screen.getByRole("link", { name: "Mi caja" }));

    expect(expanded("Caja")).toBe("false");
  });
});

describe("NavigationMenu keyboard", () => {
  it("does not open a panel when the trigger only receives the focus", async () => {
    const { user } = setup();

    await user.tab();
    await user.tab();

    expect(trigger("Caja")).toHaveFocus();
    expect(expanded("Caja")).toBe("false");
  });

  it("opens and closes with Enter, keeping the focus on the trigger", async () => {
    const { user } = setup();
    trigger("Caja").focus();

    await user.keyboard("{Enter}");
    expect(expanded("Caja")).toBe("true");
    expect(trigger("Caja")).toHaveFocus();

    await user.keyboard("{Enter}");
    expect(expanded("Caja")).toBe("false");
    expect(trigger("Caja")).toHaveFocus();
  });

  it("opens with Space", async () => {
    const { user } = setup();
    trigger("Caja").focus();

    await user.keyboard(" ");

    expect(expanded("Caja")).toBe("true");
  });

  it("opens with ArrowDown and moves the focus to the first link", async () => {
    const { user } = setup();
    trigger("Pagos").focus();

    await user.keyboard("{ArrowDown}");

    expect(expanded("Pagos")).toBe("true");
    expect(screen.getByRole("link", { name: "Pagos" })).toHaveFocus();
  });

  it("moves between the links with the arrow keys without wrapping, and with Home and End", async () => {
    const { user } = setup();
    trigger("Pagos").focus();
    await user.keyboard("{ArrowDown}");

    await user.keyboard("{ArrowUp}");
    expect(screen.getByRole("link", { name: "Pagos" })).toHaveFocus();
    await user.keyboard("{ArrowDown}");
    expect(screen.getByRole("link", { name: "Reversos de pago" })).toHaveFocus();
    await user.keyboard("{End}");
    expect(screen.getByRole("link", { name: "Recibos" })).toHaveFocus();
    await user.keyboard("{ArrowDown}");
    expect(screen.getByRole("link", { name: "Recibos" })).toHaveFocus();
    await user.keyboard("{Home}");
    expect(screen.getByRole("link", { name: "Pagos" })).toHaveFocus();
  });

  it("closes with Escape from a link and returns the focus to its trigger", async () => {
    const { user } = setup();
    trigger("Pagos").focus();
    await user.keyboard("{ArrowDown}{ArrowDown}");

    await user.keyboard("{Escape}");

    expect(expanded("Pagos")).toBe("false");
    expect(trigger("Pagos")).toHaveFocus();
  });

  it("closes with Escape from the trigger and from a panel opened by hover, without moving the pointer", async () => {
    const { user } = setup();
    await user.hover(trigger("Caja"));
    advance(150);
    expect(expanded("Caja")).toBe("true");

    await user.keyboard("{Escape}");

    expect(expanded("Caja")).toBe("false");
  });

  it("closes the panel when Tab leaves its last link, moving on to the next element", async () => {
    const { user } = setup();
    trigger("Caja").focus();
    await user.keyboard("{ArrowDown}");
    await user.keyboard("{End}");

    await user.tab();

    expect(expanded("Caja")).toBe("false");
    expect(trigger("Pagos")).toHaveFocus();
  });
});

describe("NavigationMenu current page", () => {
  it("marks the current link with aria-current=page, in the bar and inside a panel", async () => {
    const { user } = setup({ currentId: "payments-reversals" });

    await user.click(trigger("Pagos"));

    expect(screen.getByRole("link", { name: "Reversos de pago" })).toHaveAttribute("aria-current", "page");
    expect(screen.getByRole("link", { name: "Pagos" })).not.toHaveAttribute("aria-current");
  });

  it("marks a current link of the bar", () => {
    setup({ currentId: "register" });

    expect(screen.getByRole("link", { name: "Cobrar" })).toHaveAttribute("aria-current", "page");
  });

  it("marks only the trigger whose panel holds the current page, even while closed", () => {
    setup({ currentId: "payments-reversals" });

    expect(trigger("Pagos")).toHaveAttribute("aria-current", "true");
    expect(trigger("Caja")).not.toHaveAttribute("aria-current");
  });

  it("marks nothing when no item is current", () => {
    setup();

    expect(trigger("Pagos")).not.toHaveAttribute("aria-current");
    expect(screen.getByRole("link", { name: "Cobrar" })).not.toHaveAttribute("aria-current");
  });
});

describe("NavigationMenu links", () => {
  it("lets the application draw the links, for client side navigation", async () => {
    const renderLink = vi.fn(({ href, children, ...rest }: Parameters<NonNullable<NavigationMenuProps["renderLink"]>>[0]): ReactElement => (
      <a href={href} data-router="yes" {...rest}>
        {children}
      </a>
    ));
    const { user } = setup({ renderLink });

    expect(screen.getByRole("link", { name: "Cobrar" })).toHaveAttribute("data-router", "yes");
    await user.click(trigger("Caja"));
    expect(screen.getByRole("link", { name: "Mi caja" })).toHaveAttribute("data-router", "yes");
  });

  it("offers the tones of the module bar and of a plain surface", () => {
    const { unmount } = renderWithI18n(<NavigationMenu label="Marca" items={ITEMS} tone="brand" />);
    const brand = screen.getByRole("link", { name: "Cobrar" }).className;
    unmount();
    renderWithI18n(<NavigationMenu label="Superficie" items={ITEMS} tone="surface" />);

    expect(screen.getByRole("link", { name: "Cobrar" }).className).not.toBe(brand);
    expect(brand).toContain("module-bar");
  });
});
