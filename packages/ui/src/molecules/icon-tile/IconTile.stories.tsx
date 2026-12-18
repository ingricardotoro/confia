import type { Meta, StoryObj } from "@storybook/react-vite";
import { BadgePercent, GraduationCap, ReceiptText, Settings2, Wallet } from "lucide-react";
import { IconTile } from "./IconTile";

const meta = {
  title: "Molecules/IconTile",
  component: IconTile,
  args: { label: "Caja y pagos", href: "/payments/register", icon: <Wallet /> },
} satisfies Meta<typeof IconTile>;

export default meta;

type Story = StoryObj<typeof meta>;

export const Default: Story = {};

export const Compact: Story = { args: { size: "sm" } };

export const TwoLineLabel: Story = { args: { label: "Becas y descuentos", icon: <BadgePercent /> } };

export const Launcher: Story = {
  render: () => (
    <nav aria-label="Módulos" className="grid max-w-3xl grid-cols-[repeat(auto-fill,minmax(6.5rem,1fr))] gap-6">
      <IconTile label="Comunidad educativa" href="/students" icon={<GraduationCap />} />
      <IconTile label="Cargos" href="/charges" icon={<ReceiptText />} />
      <IconTile label="Caja y pagos" href="/payments/register" icon={<Wallet />} />
      <IconTile label="Becas y descuentos" href="/scholarships" icon={<BadgePercent />} />
      <IconTile label="Configuración" href="/organization" icon={<Settings2 />} />
    </nav>
  ),
};
