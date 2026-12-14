import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { currencyCredit } from "../../../test/contract-responses.ts";
import { formView } from "../../../test/form-view.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import type { CreditSibling } from "../charges-types.ts";
import { initialTransferValues } from "../credit-transfer-model.ts";
import { TransferRequestDialog, type TransferRequestDialogProps } from "./TransferRequestDialog.tsx";

// States. AW57, AW58: the request of a transfer rendered with props alone. Success: the credit and the debt of the chosen sibling are the server's figures, the
// fields are labelled and the choice of a sibling is reported. Error: the alert of a refusal and the errors of the fields come in through the form and the
// props. Loading: the dialog cannot be dismissed while it sends. Empty: no sibling to choose is told by the container (it offers no action), so the select has
// only its placeholder here.
const SIBLING: CreditSibling = {
  studentId: "00000000-0000-4000-8000-000000005002",
  studentCode: "E-000002",
  firstName: "Luis",
  lastName: "Aguilar",
  debts: [{ currency: "HNL", owed: { amount: "800.00", currency: "HNL" } }],
};
const props = (override: Partial<TransferRequestDialogProps> = {}): TransferRequestDialogProps => ({
  credit: currencyCredit(),
  siblings: [SIBLING],
  values: initialTransferValues(),
  fieldErrors: {},
  form: formView(),
  onChange: vi.fn(),
  onBlur: vi.fn(),
  onClose: vi.fn(),
  ...override,
});

describe("TransferRequestDialog", () => {
  it("AW57: shows the credit, asks for the sibling, the amount and the reason, and reports the sibling chosen", async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    renderWithAdminI18n(<TransferRequestDialog {...props({ onChange })} />);

    const dialog = within(screen.getByRole("dialog", { name: "Transferir saldo a favor a un hermano" }));
    expect(dialog.getByText("Saldo a favor disponible")).toBeInTheDocument();
    expect(dialog.getAllByText(/500\.00/).length).toBeGreaterThan(0);
    expect(dialog.queryByText("Lo que debe el hermano")).not.toBeInTheDocument();
    await user.selectOptions(dialog.getByLabelText(/Hermano que recibe/), SIBLING.studentId);
    expect(onChange).toHaveBeenCalledWith("sibling", SIBLING.studentId);
    expect(dialog.getByLabelText(/Monto a transferir/)).toBeInTheDocument();
    expect(dialog.getByLabelText(/Motivo/)).toBeInTheDocument();
  });

  it("AW57: shows what the chosen sibling owes, as the server sent it", () => {
    renderWithAdminI18n(<TransferRequestDialog {...props({ values: { sibling: SIBLING.studentId, amount: "300.00", reason: "x" } })} />);

    const dialog = within(screen.getByRole("dialog"));
    expect(dialog.getByText("Lo que debe el hermano")).toBeInTheDocument();
    expect(dialog.getAllByText(/800\.00/).length).toBeGreaterThan(0);
    expect(dialog.getByRole("option", { name: "Luis Aguilar (E-000002)" })).toBeInTheDocument();
  });

  it("AW58: shows the errors of the fields and the alert of a refusal of the server", () => {
    renderWithAdminI18n(
      <TransferRequestDialog
        {...props({
          fieldErrors: { amount: "Escriba solo dígitos y hasta dos decimales.", sibling: "Este dato es obligatorio." },
          form: formView({ alert: { message: "El monto es mayor que el saldo a favor disponible.", traceId: "01J8" } }),
        })}
      />,
    );

    expect(screen.getByText("Escriba solo dígitos y hasta dos decimales.")).toBeInTheDocument();
    expect(screen.getByText("Este dato es obligatorio.")).toBeInTheDocument();
    expect(screen.getByText("El monto es mayor que el saldo a favor disponible.")).toBeInTheDocument();
  });

  it("AW58: waits while it sends: it says so and cannot be cancelled", () => {
    renderWithAdminI18n(<TransferRequestDialog {...props({ form: formView({ submitting: true, liveMessage: "Enviando la solicitud de transferencia." }) })} />);

    expect(screen.getByText("Enviando la solicitud de transferencia.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Cancelar" })).toBeDisabled();
  });

  it("AW57: submits through the form", async () => {
    const user = userEvent.setup();
    const form = formView();
    renderWithAdminI18n(<TransferRequestDialog {...props({ form })} />);

    await user.click(screen.getByRole("button", { name: "Solicitar transferencia" }));

    expect(form.onSubmit).toHaveBeenCalled();
  });
});
