import type { Meta, StoryObj } from "@storybook/react-vite";
import { useState } from "react";
import { InfoTip, type InfoTipProps } from "./InfoTip";

// The note mounts inside the story's own canvas, so the accessibility gate, which scans the canvas,
// evaluates it. Text here is example data, not interface copy.
function Example(args: InfoTipProps) {
  const [container, setContainer] = useState<HTMLElement | null>(null);
  return (
    <div ref={setContainer} className="flex min-h-40 items-end gap-2 pt-24">
      <span className="text-sm font-medium">Código de establecimiento</span>
      {container === null ? null : <InfoTip {...args} container={container} />}
    </div>
  );
}

const meta: Meta<InfoTipProps> = {
  title: "Molecules/InfoTip",
  component: InfoTip,
  render: (args) => <Example {...args} />,
  args: {
    label: "Código de establecimiento",
    children: "Tres dígitos que identifican el establecimiento. Aparecen al inicio del número de cada factura.",
  },
};

export default meta;

type Story = StoryObj<InfoTipProps>;

export const Default: Story = {};

export const Open: Story = { args: { defaultOpen: true } };

export const OpenWithLongContent: Story = {
  args: {
    defaultOpen: true,
    children:
      "Identifica el punto de emisión asignado por la autoridad fiscal. Si el establecimiento tiene varias cajas, cada una recibe un código distinto y se declara por separado en la autorización de impresión, con su propio rango de numeración y su propia fecha límite.",
  },
};
