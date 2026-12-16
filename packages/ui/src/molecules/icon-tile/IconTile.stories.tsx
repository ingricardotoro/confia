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

export const LargeWithAccent: Story = { args: { size: "lg", accent: "teal" } };

export const TwoLineLabel: Story = { args: { label: "Becas y descuentos", icon: <BadgePercent /> } };

export const Launcher: Story = {
  render: () => (
    <nav aria-label="Módulos" className="flex max-w-3xl flex-wrap justify-center gap-6">
      <IconTile label="Comunidad educativa" href="/students" icon={<GraduationCap />} size="lg" accent="sapphire" />
      <IconTile label="Cargos" href="/charges" icon={<ReceiptText />} size="lg" accent="amber" />
      <IconTile label="Caja y pagos" href="/payments/register" icon={<Wallet />} size="lg" accent="teal" />
      <IconTile label="Becas y descuentos" href="/scholarships" icon={<BadgePercent />} size="lg" accent="rose" />
      <IconTile label="Configuración" href="/organization" icon={<Settings2 />} size="lg" accent="slate" />
    </nav>
  ),
};
