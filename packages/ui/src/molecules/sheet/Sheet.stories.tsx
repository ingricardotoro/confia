import type { Meta, StoryObj } from "@storybook/react-vite";
import { useState } from "react";
import { Button } from "../../atoms/button";
import { Input } from "../../atoms/input";
import { FormErrorSummary } from "../form-error-summary";
import { FormField } from "../form-field";
import { Sheet, type SheetProps } from "./Sheet";

// The sheet mounts inside the story's own canvas, so the accessibility gate, which scans the canvas,
// evaluates it. Text here is example data, not interface copy.
function Example(args: SheetProps) {
  const [container, setContainer] = useState<HTMLElement | null>(null);
  return (
    <div ref={setContainer}>
      {container === null ? null : <Sheet {...args} container={container} />}
    </div>
  );
}

const meta: Meta<SheetProps> = {
  title: "Molecules/Sheet",
  component: Sheet,
  render: (args) => <Example {...args} />,
  args: {
    open: true,
    onOpenChange: () => undefined,
    title: "Nuevo rango de numeración",
    description: "Registre los datos de la autorización de impresión.",
    children: (
      <FormField label="Código de establecimiento" description="3 dígitos, como 001." info="Aparece al inicio de cada factura.">
        {(control) => <Input {...control} />}
      </FormField>
    ),
    footer: (
      <>
        <Button variant="secondary">Cancelar</Button>
        <Button>Guardar</Button>
      </>
    ),
  },
};

export default meta;

type Story = StoryObj<SheetProps>;

export const Default: Story = {};

export const Large: Story = { args: { size: "lg" } };

export const Closed: Story = { args: { open: false } };

export const WithoutFooter: Story = { args: { footer: undefined } };

const TALL_FIELDS = Array.from({ length: 12 }, (_, index) => `campo-${String(index + 1)}`);
const TALL_ERRORS = TALL_FIELDS.slice(0, 2).map((controlId, index) => ({
  controlId,
  message: `Corrija el campo ${String(index + 1)}.`,
}));

// A form taller than the viewport, with the error summary on top and long titles. The body scrolls and the
// header and the footer stay in view.
export const TallFormWithErrorSummary: Story = {
  args: {
    title: "Nuevo rango de numeración para una sucursal con un nombre especialmente largo",
    children: (
      <form noValidate className="flex flex-col gap-4">
        <FormErrorSummary errors={TALL_ERRORS} />
        {TALL_FIELDS.map((controlId, index) => (
          <FormField
            key={controlId}
            label={`Campo ${String(index + 1)}`}
            controlId={controlId}
            description="Regla visible del campo."
            info="Explicación del campo."
            {...(index < TALL_ERRORS.length ? { error: `Corrija el campo ${String(index + 1)}.` } : {})}
          >
            {(control) => <Input {...control} />}
          </FormField>
        ))}
      </form>
    ),
  },
};
