import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { creditRefund } from "../../../test/contract-responses.ts";
import { formView } from "../../../test/form-view.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { initialDeliveryValues } from "../credit-refund-model.ts";
import { DeliverRefundByTransferDialog, DeliverRefundInCashDialog } from "./RefundDeliveryDialogs.tsx";

// States. AW57, AW58: the delivery of a refund rendered with props alone. Success: the cash dialog restates the request and says the cash leaves the cashier's
// own open cashbox; the transfer dialog asks the bank and the reference and nothing else (no account number). Error: the alert of a refusal and the errors of
// the fields. Loading: the dialog waits and cannot be cancelled.
const CASH = creditRefund({ status: "APPROVED", method: "CASH" });
const TRANSFER = creditRefund({ status: "APPROVED", method: "BANK_TRANSFER" });

describe("DeliverRefundInCashDialog", () => {
  it("AW57: restates the request and the consequence, and confirms through the form", async () => {
    const user = userEvent.setup();
    const form = formView();
    renderWithAdminI18n(<DeliverRefundInCashDialog refund={CASH} form={form} onClose={vi.fn()} />);

    const dialog = within(screen.getByRole("dialog", { name: "Marcar entregado el reembolso en efectivo" }));
    expect(dialog.getAllByText(/300\.00/).length).toBeGreaterThan(0);
    expect(dialog.getByText(/sale de su caja abierta/)).toBeInTheDocument();
    await user.click(dialog.getByRole("button", { name: "Marcar entregado" }));
    expect(form.onSubmit).toHaveBeenCalled();
  });

  it("AW58: tells the refusal of the server and waits while it sends", () => {
    renderWithAdminI18n(
      <DeliverRefundInCashDialog
        refund={CASH}
        form={formView({ alert: { message: "Necesita tener su propia caja abierta.", traceId: "01J8" }, submitting: true, liveMessage: "Registrando la entrega del reembolso." })}
        onClose={vi.fn()}
      />,
    );

    expect(screen.getByText("Necesita tener su propia caja abierta.")).toBeInTheDocument();
    expect(screen.getByText("Registrando la entrega del reembolso.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Cancelar" })).toBeDisabled();
  });
});

describe("DeliverRefundByTransferDialog", () => {
  const props = { refund: TRANSFER, values: initialDeliveryValues(), fieldErrors: {}, form: formView(), onChange: vi.fn(), onBlur: vi.fn(), onClose: vi.fn() };

  it("AW57: asks the bank and the reference, reports what is typed, and asks for no account number", async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    renderWithAdminI18n(<DeliverRefundByTransferDialog {...props} onChange={onChange} />);

    const dialog = within(screen.getByRole("dialog", { name: "Marcar entregado el reembolso por transferencia" }));
    expect(dialog.getByText("Transferencia bancaria")).toBeInTheDocument();
    await user.type(dialog.getByLabelText(/^Banco/), "A");
    await user.type(dialog.getByLabelText(/Referencia de la transferencia/), "T");
    expect(onChange).toHaveBeenCalledWith("bankName", "A");
    expect(onChange).toHaveBeenCalledWith("reference", "T");
    expect(dialog.queryByLabelText(/cuenta/i)).not.toBeInTheDocument();
  });

  it("AW58: shows the errors of the fields", () => {
    renderWithAdminI18n(<DeliverRefundByTransferDialog {...props} fieldErrors={{ bankName: "Este dato es obligatorio.", reference: "La referencia debe tener de 4 a 40 caracteres." }} />);

    expect(screen.getByText("Este dato es obligatorio.")).toBeInTheDocument();
    expect(screen.getByText("La referencia debe tener de 4 a 40 caracteres.")).toBeInTheDocument();
  });
});
