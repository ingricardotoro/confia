import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { createRef, useState } from "react";
import { describe, expect, it, vi } from "vitest";
import { renderWithI18n } from "../../test/render";
import { DestructiveConfirmDialog, type DestructiveConfirmDialogProps } from "./DestructiveConfirmDialog";

function setup(props: Partial<DestructiveConfirmDialogProps> = {}) {
  const onConfirm = vi.fn();
  const onCancel = vi.fn();
  renderWithI18n(
    <DestructiveConfirmDialog
      open
      title="Reversar el pago"
      description="Revise el efecto antes de confirmar."
      consequence="Los 2 cargos que este pago canceló volverán a quedar abiertos."
      confirmationWord="REVERSAR"
      confirmLabel="Reversar el pago"
      onConfirm={onConfirm}
      onCancel={onCancel}
      {...props}
    />,
  );
  return { onConfirm, onCancel, user: userEvent.setup() };
}

const confirmButton = () => screen.getByRole("button", { name: /Reversar el pago/ });
const field = () => screen.getByLabelText(/Para confirmar, escribir REVERSAR/);

describe("DestructiveConfirmDialog", () => {
  it("names the action, shows the consequence and says why the button is disabled", () => {
    setup();

    expect(screen.getByRole("dialog", { name: "Reversar el pago" })).toBeInTheDocument();
    expect(screen.getByText("Los 2 cargos que este pago canceló volverán a quedar abiertos.")).toBeVisible();
    expect(confirmButton()).toBeDisabled();
    expect(field()).toHaveAccessibleDescription(/coincide exactamente, en mayúsculas/);
  });

  it("puts the initial focus on Cancel, so Enter on open never confirms", async () => {
    const { onConfirm } = setup();

    expect(await screen.findByRole("button", { name: "Cancelar" })).toHaveFocus();
    await userEvent.keyboard("{Enter}");
    expect(onConfirm).not.toHaveBeenCalled();
  });

  it("keeps the button disabled while the word differs, in case, in spaces or in length", async () => {
    const { user } = setup();

    for (const attempt of ["reversar", "REVERSA", "REVERSAR ", " REVERSAR"]) {
      await user.clear(field());
      await user.type(field(), attempt);
      expect(confirmButton()).toBeDisabled();
    }
  });

  it("enables the button when the word matches exactly, and confirms once by click and by Enter", async () => {
    const { user, onConfirm } = setup();

    await user.type(field(), "REVERSAR");
    expect(confirmButton()).toBeEnabled();
    await user.click(confirmButton());
    expect(onConfirm).toHaveBeenCalledTimes(1);

    await user.type(field(), "{Enter}");
    expect(onConfirm).toHaveBeenCalledTimes(2);
  });

  it("never enables the button when the confirmation word is empty", () => {
    setup({ confirmationWord: "" });

    expect(screen.getByRole("button", { name: /Reversar el pago/ })).toBeDisabled();
  });

  it("does not confirm with Enter while the word does not match", async () => {
    const { user, onConfirm } = setup();

    await user.type(field(), "REVER{Enter}");

    expect(onConfirm).not.toHaveBeenCalled();
  });

  it("cancels with the button and with Escape", async () => {
    const { user, onCancel } = setup();

    await user.click(screen.getByRole("button", { name: "Cancelar" }));
    await user.keyboard("{Escape}");

    expect(onCancel).toHaveBeenCalledTimes(2);
  });

  it("while submitting: the button is busy and does not confirm again, cancel is disabled and Escape does not close", async () => {
    const { user, onConfirm, onCancel } = setup({ submitting: true });

    await user.type(field(), "REVERSAR");
    expect(confirmButton()).toHaveAttribute("aria-busy", "true");
    await user.click(confirmButton());
    await user.keyboard("{Escape}");

    expect(onConfirm).not.toHaveBeenCalled();
    expect(onCancel).not.toHaveBeenCalled();
    expect(screen.getByRole("button", { name: "Cancelar" })).toBeDisabled();
  });

  it("announces a refusal of the server with its detail", () => {
    setup({ error: "La caja ya no está abierta.", errorDetail: "Referencia: 7f3a9c" });

    const alert = screen.getByRole("alert");
    expect(alert).toHaveTextContent("La caja ya no está abierta.");
    expect(alert).toHaveTextContent("Referencia: 7f3a9c");
  });

  it("shows the restated context between the consequence and the word", () => {
    setup({ children: <p>Motivo del solicitante</p> });

    expect(screen.getByText("Motivo del solicitante")).toBeVisible();
  });

  it("forgets the typed word when it closes and opens again", async () => {
    function Harness() {
      const [open, setOpen] = useState(true);
      return (
        <>
          <button
            type="button"
            onClick={() => {
              setOpen(true);
            }}
          >
            Abrir
          </button>
          <DestructiveConfirmDialog
            open={open}
            title="Reversar el pago"
            description="Revise."
            consequence="Consecuencia."
            confirmationWord="REVERSAR"
            confirmLabel="Reversar el pago"
            onConfirm={() => undefined}
            onCancel={() => {
              setOpen(false);
            }}
          />
        </>
      );
    }
    const user = userEvent.setup();
    renderWithI18n(<Harness />);

    await user.type(field(), "REVERSAR");
    await user.click(screen.getByRole("button", { name: "Cancelar" }));
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Abrir" }));

    expect(field()).toHaveValue("");
    expect(confirmButton()).toBeDisabled();
  });

  it("says what is happening in a polite region and hands the refusal to the caller to focus", () => {
    const errorRef = createRef<HTMLDivElement>();
    setup({ submitting: true, statusMessage: "Reversando el pago.", error: "No se pudo.", errorRef });

    expect(screen.getByText("Reversando el pago.")).toHaveAttribute("aria-live", "polite");
    expect(errorRef.current).toHaveTextContent("No se pudo.");
  });
});
