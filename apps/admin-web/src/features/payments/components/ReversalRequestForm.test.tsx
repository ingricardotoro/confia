import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { paymentBody } from "../../../test/contract-responses.ts";
import { formView } from "../../../test/form-view.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { ReversalRequestForm, type ReversalRequestFormProps } from "./ReversalRequestForm.tsx";

// States. AW57, AW58: the request of a reversal rendered with props alone. Loading: `form.submitting`, drawn by the dialog. Error: the error of the reason and
// the alert of the failure the form holds. Empty does not apply: a form lists no data. Success: it shows the payment and its amount as the server holds
// it, writes the consequence, says what happens to the cash only for a cash payment, asks for a reason of 20 to 500 characters and counts what is typed.
function props(override: Partial<ReversalRequestFormProps> = {}): ReversalRequestFormProps {
  return { payment: paymentBody({ method: "CASH", receivedOn: "2026-11-20" }), reason: "", form: formView(), onReasonChange: vi.fn(), onReasonBlur: vi.fn(), onClose: vi.fn(), ...override };
}

describe("ReversalRequestForm", () => {
  it("AW57: names the payment, shows its amount and writes what an approval does, including the cash of the session when it was cash", () => {
    renderWithAdminI18n(<ReversalRequestForm {...props()} />);

    const dialog = screen.getByRole("dialog", { name: "Solicitar el reverso del pago" });
    expect(within(dialog).getByText(/Pago de EST-0001 recibido el .*2026/)).toBeInTheDocument();
    expect(within(dialog).getByText("1,150.00 lempiras hondureños")).toBeInTheDocument();
    expect(within(dialog).getByText(/vuelven a quedar abiertos/)).toBeInTheDocument();
    expect(within(dialog).getByText(/el efectivo esperado de la caja en que se cobró baja en ese mismo importe/)).toBeInTheDocument();
    expect(within(dialog).getByRole("button", { name: "Solicitar reverso" })).toBeInTheDocument();
  });

  it("AW57: says nothing of the cash for a transfer", () => {
    renderWithAdminI18n(<ReversalRequestForm {...props({ payment: paymentBody({ method: "BANK_TRANSFER" }) })} />);

    expect(screen.queryByText(/efectivo esperado/)).not.toBeInTheDocument();
  });

  it("AW57: asks for a reason of 20 to 500 characters, reports what is typed and the end of the edit, and counts the characters the server counts", async () => {
    const user = userEvent.setup();
    const onReasonChange = vi.fn();
    const onReasonBlur = vi.fn();
    renderWithAdminI18n(<ReversalRequestForm {...props({ onReasonChange, onReasonBlur, reason: ` ${"a".repeat(19)}😀 ` })} />);

    const reason = screen.getByRole("textbox", { name: /Motivo del reverso/ });
    expect(reason).toBeRequired();
    expect(screen.getByText(/De 20 a 500 caracteres/)).toBeInTheDocument();
    expect(screen.getByText("20 de 500 caracteres")).toBeInTheDocument();
    await user.type(reason, "N");
    await user.tab();

    expect(onReasonChange).toHaveBeenCalled();
    expect(onReasonBlur).toHaveBeenCalled();
  });

  it("AW57: shows the error of the reason in words, and the failure the form holds with the confirm button busy while it sends", () => {
    renderWithAdminI18n(
      <ReversalRequestForm
        {...props({ reasonError: "Escriba de 20 a 500 caracteres.", form: formView({ submitting: true, alert: { message: "Este pago no se puede reversar.", traceId: "01J8Z4K2QF9P0X" } }) })}
      />,
    );

    expect(screen.getByRole("textbox", { name: /Motivo del reverso/ })).toBeInvalid();
    expect(screen.getByText("Escriba de 20 a 500 caracteres.")).toBeInTheDocument();
    expect(screen.getByText("Este pago no se puede reversar.")).toBeInTheDocument();
    expect(screen.getByText(/Identificador para soporte: 01J8Z4K2QF9P0X/)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /Solicitar reverso/ })).toHaveAttribute("aria-busy", "true");
  });
});
