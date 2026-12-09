import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { paymentReversal } from "../../../test/contract-responses.ts";
import { formView } from "../../../test/form-view.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { ApproveReversalDialog, RejectReversalDialog, type RejectReversalDialogProps } from "./ReversalDecisionDialogs.tsx";

// States. AW57, AW58: the two decision dialogs of a reversal request rendered with props alone. Loading: `form.submitting`, drawn by the dialog. Error: the
// error of the reason and the alert of the failure the form holds. Empty does not apply: a dialog lists no data. Success: each restates the request it decides,
// with the amount the server holds and the reason of whoever asked, so the decision is never blind; the approval asks for the word REVERSAR before it enables.
const REQUEST = paymentReversal({ studentCode: "EST-0001" });

function rejectProps(override: Partial<RejectReversalDialogProps> = {}): RejectReversalDialogProps {
  return { request: REQUEST, reason: "", form: formView(), onReasonChange: vi.fn(), onReasonBlur: vi.fn(), onClose: vi.fn(), ...override };
}

describe("ApproveReversalDialog", () => {
  it("AW57: restates the student, the amount and the reason of the request, says what approving does, and keeps the button disabled until REVERSAR is typed", async () => {
    const user = userEvent.setup();
    const form = formView();
    renderWithAdminI18n(<ApproveReversalDialog request={REQUEST} form={form} onClose={vi.fn()} />);

    const dialog = screen.getByRole("dialog", { name: "Reversar el pago" });
    expect(within(dialog).getByText("EST-0001")).toBeInTheDocument();
    expect(within(dialog).getByText("1,500.00 lempiras hondureños")).toBeInTheDocument();
    expect(within(dialog).getByText(REQUEST.reason)).toBeInTheDocument();
    expect(within(dialog).getByText(/volverán a quedar abiertos y su saldo aumentará/)).toBeInTheDocument();
    const confirm = within(dialog).getByRole("button", { name: "Reversar el pago" });
    expect(confirm).toBeDisabled();
    await user.type(within(dialog).getByLabelText(/Para confirmar, escribir REVERSAR/), "REVERSAR");
    expect(confirm).toBeEnabled();
    await user.click(confirm);

    expect(form.onSubmit).toHaveBeenCalledTimes(1);
  });

  it("AW57: names the failure the form holds with its trace, and keeps the confirm button busy while it sends", () => {
    renderWithAdminI18n(
      <ApproveReversalDialog
        request={REQUEST}
        form={formView({ submitting: true, liveMessage: "Reversando el pago.", alert: { message: "Quien solicitó el reverso no puede aprobarlo ni rechazarlo.", traceId: "01J8Z4K2QF9P0X" } })}
        onClose={vi.fn()}
      />,
    );

    const dialog = screen.getByRole("dialog");
    expect(within(dialog).getByText("Quien solicitó el reverso no puede aprobarlo ni rechazarlo.")).toBeInTheDocument();
    expect(within(dialog).getByText(/Identificador para soporte: 01J8Z4K2QF9P0X/)).toBeInTheDocument();
    expect(within(dialog).getByText("Reversando el pago.")).toBeInTheDocument();
    expect(within(dialog).getByRole("button", { name: /Reversar el pago/ })).toHaveAttribute("aria-busy", "true");
  });
});

describe("RejectReversalDialog", () => {
  it("AW57: asks for a reason of 20 to 500 characters and reports what is typed and the end of the edit", async () => {
    const user = userEvent.setup();
    const onReasonChange = vi.fn();
    const onReasonBlur = vi.fn();
    renderWithAdminI18n(<RejectReversalDialog {...rejectProps({ onReasonChange, onReasonBlur })} />);

    const dialog = screen.getByRole("dialog", { name: "Rechazar el reverso" });
    const reason = within(dialog).getByRole("textbox", { name: /Motivo del rechazo/ });
    expect(reason).toBeRequired();
    expect(within(dialog).getByText(/De 20 a 500 caracteres/)).toBeInTheDocument();
    expect(within(dialog).getByText(REQUEST.reason)).toBeInTheDocument();
    await user.type(reason, "N");
    await user.tab();

    expect(onReasonChange).toHaveBeenCalledWith("N");
    expect(onReasonBlur).toHaveBeenCalled();
    expect(within(dialog).getByRole("button", { name: "Rechazar reverso" })).toBeInTheDocument();
  });

  it("AW57: shows the error of the reason in words", () => {
    renderWithAdminI18n(<RejectReversalDialog {...rejectProps({ reasonError: "Escriba de 20 a 500 caracteres." })} />);

    expect(screen.getByRole("textbox", { name: /Motivo del rechazo/ })).toBeInvalid();
    expect(screen.getByText("Escriba de 20 a 500 caracteres.")).toBeInTheDocument();
  });
});
