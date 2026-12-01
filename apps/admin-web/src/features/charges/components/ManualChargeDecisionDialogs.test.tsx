import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { manualChargeRequest } from "../../../test/contract-responses.ts";
import { formView } from "../../../test/form-view.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { ApproveManualChargeDialog, RejectManualChargeDialog, type RejectManualChargeDialogProps } from "./ManualChargeDecisionDialogs.tsx";

// States. AW57, AW58: the two decision dialogs of a manual charge request rendered with props alone. Loading: `form.submitting`, drawn by the dialog.
// Error: the error of the reason and the alert of the failure the form holds. Empty does not apply: a dialog lists no data. Success: each restates the
// request it decides, with the total the server computed, so the decision is never blind, and says what it does.
const REQUEST = manualChargeRequest({ studentCode: "EST-0001" });

function rejectProps(override: Partial<RejectManualChargeDialogProps> = {}): RejectManualChargeDialogProps {
  return { request: REQUEST, reason: "", form: formView(), onReasonChange: vi.fn(), onReasonBlur: vi.fn(), onClose: vi.fn(), ...override };
}

describe("ApproveManualChargeDialog", () => {
  it("AW57: restates the student, the concept, the month and the total, and says that approving creates the charge", () => {
    renderWithAdminI18n(<ApproveManualChargeDialog request={REQUEST} form={formView()} onClose={vi.fn()} />);

    const dialog = screen.getByRole("dialog", { name: "Aprobar cargo manual" });
    expect(within(dialog).getByText("EST-0001")).toBeInTheDocument();
    expect(within(dialog).getByText("Reposición de carné")).toBeInTheDocument();
    expect(within(dialog).getByText("2027-02")).toBeInTheDocument();
    expect(within(dialog).getByText("575.00 lempiras hondureños")).toBeInTheDocument();
    expect(within(dialog).getByText(/el cargo se crea en la cuenta del estudiante/)).toBeInTheDocument();
    expect(within(dialog).getByRole("button", { name: "Aprobar cargo" })).toBeInTheDocument();
  });

  it("AW57: names the failure the form holds, and keeps the confirm button busy while it sends", () => {
    renderWithAdminI18n(
      <ApproveManualChargeDialog
        request={REQUEST}
        form={formView({ submitting: true, alert: { message: "Quien solicitó el cargo no puede aprobarlo ni rechazarlo.", traceId: "01J8Z4K2QF9P0X" } })}
        onClose={vi.fn()}
      />,
    );

    const dialog = screen.getByRole("dialog");
    expect(within(dialog).getByText("Quien solicitó el cargo no puede aprobarlo ni rechazarlo.")).toBeInTheDocument();
    expect(within(dialog).getByText(/Identificador para soporte: 01J8Z4K2QF9P0X/)).toBeInTheDocument();
    expect(within(dialog).getByRole("button", { name: /Aprobar cargo/ })).toHaveAttribute("aria-busy", "true");
  });
});

describe("RejectManualChargeDialog", () => {
  it("AW57: asks for a reason of 20 to 500 characters and reports what is typed and the end of the edit", async () => {
    const user = userEvent.setup();
    const onReasonChange = vi.fn();
    const onReasonBlur = vi.fn();
    renderWithAdminI18n(<RejectManualChargeDialog {...rejectProps({ onReasonChange, onReasonBlur })} />);

    const dialog = screen.getByRole("dialog", { name: "Rechazar cargo manual" });
    const reason = within(dialog).getByRole("textbox", { name: /Motivo del rechazo/ });
    expect(reason).toBeRequired();
    expect(within(dialog).getByText(/de 20 a 500 caracteres/)).toBeInTheDocument();
    await user.type(reason, "N");
    await user.tab();

    expect(onReasonChange).toHaveBeenCalledWith("N");
    expect(onReasonBlur).toHaveBeenCalled();
    expect(within(dialog).getByRole("button", { name: "Rechazar solicitud" })).toBeInTheDocument();
  });

  it("AW57: shows the error of the reason in words", () => {
    renderWithAdminI18n(<RejectManualChargeDialog {...rejectProps({ reasonError: "Escriba de 20 a 500 caracteres." })} />);

    expect(screen.getByRole("textbox", { name: /Motivo del rechazo/ })).toBeInvalid();
    expect(screen.getByText("Escriba de 20 a 500 caracteres.")).toBeInTheDocument();
  });
});
