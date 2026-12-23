import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { invoiceLine } from "../../../shared/test-support/invoice-responses.ts";
import { formView } from "../../../test/form-view.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { ConfirmCreditNoteDialog, type ConfirmCreditNoteDialogProps } from "./ConfirmCreditNoteDialog.tsx";

// States. AW57, AW58: the confirmation of a credit note rendered with props alone. Loading: the buttons wait while the request is in flight. Error: the alert of a refusal comes in through the
// form. Empty does not apply: the step is only reached with at least one line credited. Success: the dialog restates the invoice, each credited line with the amount typed, the reason and its
// explanation, says that the document cannot be undone, that it leaves a credit and that its values are provisional, and shows no total (the server adds the note up).
function props(override: Partial<ConfirmCreditNoteDialogProps> = {}): ConfirmCreditNoteDialogProps {
  return {
    invoiceNumber: "001-002-01-00000007",
    credited: [
      { line: invoiceLine({ lineNumber: 1, description: "Mensualidad" }), amount: "100" },
      { line: invoiceLine({ lineNumber: 2, description: "Matrícula" }), amount: "25.5" },
    ],
    reason: "Otro (con explicación)",
    reasonText: "Cobro duplicado",
    form: formView(),
    onBack: vi.fn(),
    onClose: vi.fn(),
    ...override,
  };
}

describe("ConfirmCreditNoteDialog", () => {
  it("AW57: restates the invoice, each line with its amount formatted, the reason and its words, and says what issuing does", () => {
    renderWithAdminI18n(<ConfirmCreditNoteDialog {...props()} />);

    const dialog = screen.getByRole("dialog", { name: "Confirmar la nota de crédito" });
    expect(within(dialog).getByText("001-002-01-00000007")).toBeInTheDocument();
    expect(within(dialog).getByText("Línea 1: Mensualidad")).toBeInTheDocument();
    expect(within(dialog).getAllByText(/100\.00/).length).toBeGreaterThan(0);
    expect(within(dialog).getAllByText(/25\.50/).length).toBeGreaterThan(0);
    expect(within(dialog).getByText("Otro (con explicación)")).toBeInTheDocument();
    expect(within(dialog).getByText("Cobro duplicado")).toBeInTheDocument();
    expect(within(dialog).getByText(/no se puede editar, borrar ni reemplazar/)).toBeInTheDocument();
    expect(within(dialog).getByText(/saldo a favor del estudiante/)).toBeInTheDocument();
    expect(within(dialog).getByText(/provisionales hasta que el contador los valide/)).toBeInTheDocument();
  });

  it("AW57: leaves out the explanation when there is none", () => {
    renderWithAdminI18n(<ConfirmCreditNoteDialog {...props({ reasonText: "" })} />);

    expect(screen.queryByText("Explicación")).not.toBeInTheDocument();
  });

  it("AW57: goes back to the first step and sends the form when confirmed", async () => {
    const user = userEvent.setup();
    const onBack = vi.fn();
    const form = formView();
    renderWithAdminI18n(<ConfirmCreditNoteDialog {...props({ onBack, form })} />);

    await user.click(screen.getByRole("button", { name: "Volver a editar" }));
    expect(onBack).toHaveBeenCalledOnce();
    await user.click(screen.getByRole("button", { name: "Emitir nota de crédito" }));
    expect(form.onSubmit).toHaveBeenCalled();
  });

  it("AW58: tells the refusal in the alert, and waits while it sends, with no way back meanwhile", () => {
    renderWithAdminI18n(<ConfirmCreditNoteDialog {...props({ form: formView({ submitting: true, alert: { message: "No se emitió la nota." }, liveMessage: "Emitiendo la nota de crédito." }) })} />);

    expect(screen.getByText("No se emitió la nota.")).toBeInTheDocument();
    expect(screen.getByText("Emitiendo la nota de crédito.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Volver a editar" })).toBeDisabled();
    expect(screen.getByRole("button", { name: /Emitir nota de crédito/ })).toHaveAttribute("aria-busy", "true");
  });
});
