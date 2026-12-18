import type { Meta, StoryObj } from "@storybook/react-vite";
import { findByRole } from "@testing-library/dom";
import userEvent from "@testing-library/user-event";
import { NavigationMenu, type NavigationMenuItem } from "./NavigationMenu";

// Text here is example data, not interface copy.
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
    ],
  },
];

const meta = {
  title: "Molecules/NavigationMenu",
  component: NavigationMenu,
  args: { label: "Navegación principal", items: ITEMS },
  decorators: [
    (Story, { args }) => (
      <div className={args.tone === "surface" ? "min-h-40 bg-bg-surface" : "min-h-40"}>
        <div className={args.tone === "surface" ? "h-12 border-b border-border-subtle" : "h-12 bg-module-bar-bg"}>
          <Story />
        </div>
      </div>
    ),
  ],
} satisfies Meta<typeof NavigationMenu>;

export default meta;

type Story = StoryObj<typeof meta>;

export const Default: Story = {};

/** The current page sits inside a group: the trigger carries the indicator and weight, not only color. */
export const CurrentInGroup: Story = { args: { currentId: "payments-reversals" } };

export const CurrentLink: Story = { args: { currentId: "register" } };

export const Surface: Story = { args: { tone: "surface", currentId: "payments-reversals" } };

const openPayments: NonNullable<Story["play"]> = async ({ canvasElement }) => {
  const trigger = await findByRole(canvasElement, "button", { name: "Pagos" });
  await userEvent.click(trigger);
};

/** A panel pinned open with the current page inside it, as the accessibility gate must see it. */
export const PanelOpen: Story = { args: { currentId: "payments-reversals" }, play: openPayments };

export const PanelOpenSurface: Story = { args: { tone: "surface", currentId: "payments-reversals" }, play: openPayments };
