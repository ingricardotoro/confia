import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { creditTransfer } from "../../../test/contract-responses.ts";
import { formView } from "../../../test/form-view.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { ApproveTransferDialog, RejectTransferDialog } from "./TransferDecisionDialogs.tsx";

// States. AW57, AW58: the decision on a transfer rendered with props alone. Success: both dialogs restate who gives, who receives, how much (the server's figure)
// and why, the approval says what it does and the rejection asks for a reason. Error: the alert of a refusal and the error of the reason. Loading: the dialog
// waits and cannot be cancelled.
const REQUEST = creditTransfer();

describe("ApproveTransferDialog", () => {
  it("AW57: restates the request and the consequence, and confirms through the form", async () => {
    const user = userEvent.setup();
    const form = formView();
    renderWithAdminI18n(<ApproveTransferDialog request={REQUEST} form={form} onClose={vi.fn()} />);

    const dialog = within(screen.getByRole("dialog", { name: "Aprobar la transferencia" }));
    expect(dialog.getByText("E-000001")).toBeInTheDocument();
    expect(dialog.getByText("E-000002")).toBeInTheDocument();
    expect(dialog.getAllByText(/300\.00/).length).toBeGreaterThan(0);
    expect(dialog.getByText("El hermano tiene una deuda abierta y la familia lo pidió.")).toBeInTheDocument();
    expect(dialog.getByText(/se aplica de inmediato a los cargos abiertos del hermano/)).toBeInTheDocument();
    await user.click(dialog.getByRole("button", { name: "Aprobar transferencia" }));
    expect(form.onSubmit).toHaveBeenCalled();
  });

  it("AW58: tells the refusal of the server and waits while it sends", () => {
    renderWithAdminI18n(
      <ApproveTransferDialog
        request={REQUEST}
        form={formView({ alert: { message: "Quien solicitó la transferencia no puede aprobarla.", traceId: "01J8" }, submitting: true, liveMessage: "Aprobando la transferencia." })}
        onClose={vi.fn()}
      />,
    );

    expect(screen.getByText("Quien solicitó la transferencia no puede aprobarla.")).toBeInTheDocument();
    expect(screen.getByText("Aprobando la transferencia.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Cancelar" })).toBeDisabled();
  });
});

describe("RejectTransferDialog", () => {
  it("AW57: restates the request, asks for the reason and reports what is typed", async () => {
    const user = userEvent.setup();
    const onReasonChange = vi.fn();
    renderWithAdminI18n(<RejectTransferDialog request={REQUEST} reason="" form={formView()} onReasonChange={onReasonChange} onReasonBlur={vi.fn()} onClose={vi.fn()} />);

    const dialog = within(screen.getByRole("dialog", { name: "Rechazar la transferencia" }));
    expect(dialog.getAllByText(/300\.00/).length).toBeGreaterThan(0);
    await user.type(dialog.getByLabelText(/Motivo del rechazo/), "a");
    expect(onReasonChange).toHaveBeenCalledWith("a");
  });

  it("AW58: shows the error of the reason", () => {
    renderWithAdminI18n(
      <RejectTransferDialog request={REQUEST} reason="corto" reasonError="Escriba entre 20 y 500 caracteres." form={formView()} onReasonChange={vi.fn()} onReasonBlur={vi.fn()} onClose={vi.fn()} />,
    );

    expect(screen.getByText("Escriba entre 20 y 500 caracteres.")).toBeInTheDocument();
  });
});
