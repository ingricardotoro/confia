import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { creditRefund } from "../../../test/contract-responses.ts";
import { formView } from "../../../test/form-view.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { ApproveRefundDialog, CancelRefundDialog, RejectRefundDialog } from "./RefundDecisionDialogs.tsx";

// States. AW57, AW58: the decisions on a refund rendered with props alone. Success: every dialog restates the student, the method, how much (the server's
// figure) and why, the approval says what it does and the rejection and the cancellation ask for a reason. Error: the alert of a refusal and the error of the
// reason. Loading: the dialog waits and cannot be cancelled.
const REFUND = creditRefund();

describe("ApproveRefundDialog", () => {
  it("AW57: restates the request and the consequence, and confirms through the form", async () => {
    const user = userEvent.setup();
    const form = formView();
    renderWithAdminI18n(<ApproveRefundDialog refund={REFUND} form={form} onClose={vi.fn()} />);

    const dialog = within(screen.getByRole("dialog", { name: "Aprobar el reembolso" }));
    expect(dialog.getByText("E-000001")).toBeInTheDocument();
    expect(dialog.getByText("Efectivo")).toBeInTheDocument();
    expect(dialog.getAllByText(/300\.00/).length).toBeGreaterThan(0);
    expect(dialog.getByText("La familia pidió que se devuelva el saldo a favor.")).toBeInTheDocument();
    expect(dialog.getByText(/el monto se reserva/)).toBeInTheDocument();
    await user.click(dialog.getByRole("button", { name: "Aprobar reembolso" }));
    expect(form.onSubmit).toHaveBeenCalled();
  });

  it("AW58: tells the refusal of the server and waits while it sends", () => {
    renderWithAdminI18n(
      <ApproveRefundDialog
        refund={REFUND}
        form={formView({ alert: { message: "Quien solicitó el reembolso no puede aprobarlo.", traceId: "01J8" }, submitting: true, liveMessage: "Aprobando el reembolso." })}
        onClose={vi.fn()}
      />,
    );

    expect(screen.getByText("Quien solicitó el reembolso no puede aprobarlo.")).toBeInTheDocument();
    expect(screen.getByText("Aprobando el reembolso.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Cancelar" })).toBeDisabled();
  });
});

describe.each([
  ["RejectRefundDialog", RejectRefundDialog, "Rechazar el reembolso", /Motivo del rechazo/],
  ["CancelRefundDialog", CancelRefundDialog, "Cancelar el reembolso", /Motivo de la cancelación/],
] as const)("%s", (_name, Dialog, title, label) => {
  it("AW57: restates the request, asks for the reason and reports what is typed", async () => {
    const user = userEvent.setup();
    const onReasonChange = vi.fn();
    renderWithAdminI18n(<Dialog refund={REFUND} reason="" form={formView()} onReasonChange={onReasonChange} onReasonBlur={vi.fn()} onClose={vi.fn()} />);

    const dialog = within(screen.getByRole("dialog", { name: title }));
    expect(dialog.getAllByText(/300\.00/).length).toBeGreaterThan(0);
    await user.type(dialog.getByLabelText(label), "a");
    expect(onReasonChange).toHaveBeenCalledWith("a");
  });

  it("AW58: shows the error of the reason", () => {
    renderWithAdminI18n(
      <Dialog refund={REFUND} reason="corto" reasonError="Escriba entre 20 y 500 caracteres." form={formView()} onReasonChange={vi.fn()} onReasonBlur={vi.fn()} onClose={vi.fn()} />,
    );

    expect(screen.getByText("Escriba entre 20 y 500 caracteres.")).toBeInTheDocument();
  });
});
