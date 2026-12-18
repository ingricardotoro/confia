import type { Meta, StoryObj } from "@storybook/react-vite";
import { Button } from "./Button";

const meta = {
  title: "Atoms/Button",
  component: Button,
  args: { children: "Registrar pago" },
} satisfies Meta<typeof Button>;

export default meta;

type Story = StoryObj<typeof meta>;

export const Default: Story = {};

export const Primary: Story = { args: { variant: "primary" } };

export const Secondary: Story = { args: { variant: "secondary" } };

export const Subtle: Story = { args: { variant: "subtle" } };

export const Destructive: Story = { args: { variant: "destructive", children: "Anular factura" } };

export const Link: Story = { args: { variant: "link", children: "Ver detalle" } };

// Only for the module bar (docs/cortes/admin-web-app-launcher.md section 8.4), so it is drawn on it.
export const Inverse: Story = {
  args: { variant: "inverse", children: "Cerrar sesión" },
  decorators: [
    (Story) => (
      <div className="flex h-12 items-center bg-module-bar-bg px-3">
        <Story />
      </div>
    ),
  ],
};

export const Loading: Story = { args: { loading: true } };

export const Disabled: Story = { args: { disabled: true } };

export const Sizes: Story = {
  render: (args) => (
    <div className="flex items-center gap-4">
      <Button {...args} size="sm" />
      <Button {...args} size="md" />
      <Button {...args} size="lg" />
    </div>
  ),
};
