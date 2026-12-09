import type { Meta, StoryObj } from "@storybook/react-vite";
import { findByLabelText } from "@testing-library/dom";
import userEvent from "@testing-library/user-event";
import { useState } from "react";
import { DestructiveConfirmDialog, type DestructiveConfirmDialogProps } from "./DestructiveConfirmDialog";

// The dialog mounts inside the story's own canvas, so the accessibility gate, which scans the canvas, evaluates it.
// Text here is example data, not interface copy.
function Example(args: DestructiveConfirmDialogProps) {
  const [container, setContainer] = useState<HTMLElement | null>(null);
  return (
    <div ref={setContainer}>{container === null ? null : <DestructiveConfirmDialog {...args} container={container} />}</div>
  );
}

const WORD_LABEL = /Para confirmar, escribir REVERSAR/;

// Types into the field, so the state is the one a person reaches and not a prop that bypasses the field.
const typeInto = (text: string): NonNullable<Story["play"]> =>
  async ({ canvasElement }) => {
    const field = await findByLabelText(canvasElement, WORD_LABEL);
    await userEvent.type(field, text);
  };

const meta: Meta<DestructiveConfirmDialogProps> = {
  title: "Molecules/DestructiveConfirmDialog",
  component: DestructiveConfirmDialog,
  render: (args) => <Example {...args} />,
  args: {
    open: true,
    title: "Reversar el pago",
    description: "Revise el efecto antes de confirmar.",
    consequence:
      "Se emitirá un asiento de reverso por L 1,500.00. Los 2 cargos que este pago canceló volverán a quedar abiertos. El pago original no se borra: queda en el historial con estado Reversado.",
    confirmationWord: "REVERSAR",
    confirmLabel: "Reversar el pago",
    onConfirm: () => undefined,
    onCancel: () => undefined,
  },
};

export default meta;

type Story = StoryObj<DestructiveConfirmDialogProps>;

/** Idle: nothing typed, the confirm button disabled and the reason written above it. */
export const Default: Story = {};

/** What is being decided, restated between the consequence and the word. */
export const WithContext: Story = {
  args: {
    children: (
      <dl className="grid grid-cols-[auto_1fr] gap-x-4 gap-y-1 text-sm">
        <dt className="text-text-secondary">Motivo</dt>
        <dd>Cobro duplicado por error de captura en la caja 2.</dd>
      </dl>
    ),
  },
};

/** The word typed does not match: the button stays disabled. */
export const TypedWrong: Story = { play: typeInto("reversar") };

/** The word matches exactly: the button is enabled. */
export const Ready: Story = { play: typeInto("REVERSAR") };

/** The request is in flight: busy button, cancel disabled, the dialog cannot be dismissed. */
export const Submitting: Story = { args: { submitting: true }, play: typeInto("REVERSAR") };

/** The server refused: the message is announced above the consequence and the word stays typed. */
export const Error: Story = {
  args: {
    error: "La caja ya no está abierta, así que no se hizo ningún cambio.",
    errorDetail: "Referencia de soporte: 7f3a9c",
  },
  play: typeInto("REVERSAR"),
};
