import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { currencyCredit } from "../../../test/contract-responses.ts";
import { formView } from "../../../test/form-view.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { initialRefundValues } from "../credit-refund-model.ts";
import { RefundRequestDialog, type RefundRequestDialogProps } from "./RefundRequestDialog.tsx";

// States. AW57, AW58: the request of a refund rendered with props alone. Loading: the guardians are read, so a skeleton and a spoken status stand where the
// select goes. Error: the guardians failed with a retry, and the errors of the fields and the alert of a refusal come in through the props and the form. Empty:
// a student with no current guardian says so. Success: the credit is the server's figure, the fields are labelled and what is chosen is reported.
const GUARDIAN = { id: "00000000-0000-4000-8000-000000006001", name: "Rosa Mejía", code: "P-000001" };
const props = (override: Partial<RefundRequestDialogProps> = {}): RefundRequestDialogProps => ({
  credit: currencyCredit(),
  guardians: { kind: "ready", guardians: [GUARDIAN] },
  values: initialRefundValues(),
  fieldErrors: {},
  form: formView(),
  onChange: vi.fn(),
  onBlur: vi.fn(),
  onClose: vi.fn(),
  ...override,
});

describe("RefundRequestDialog", () => {
  it("AW57: shows the credit, asks for the guardian, the method, the amount and the reason, and reports what is chosen", async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    renderWithAdminI18n(<RefundRequestDialog {...props({ onChange })} />);

    const dialog = within(screen.getByRole("dialog", { name: "Reembolsar saldo a favor" }));
    expect(dialog.getByText("Saldo a favor disponible")).toBeInTheDocument();
    expect(dialog.getAllByText(/500\.00/).length).toBeGreaterThan(0);
    await user.selectOptions(dialog.getByLabelText(/Encargado que recibe/), GUARDIAN.id);
    await user.selectOptions(dialog.getByLabelText(/Medio de entrega/), "BANK_TRANSFER");
    expect(onChange).toHaveBeenCalledWith("guardian", GUARDIAN.id);
    expect(onChange).toHaveBeenCalledWith("method", "BANK_TRANSFER");
    expect(dialog.getByLabelText(/Monto a reembolsar/)).toBeInTheDocument();
    expect(dialog.getByLabelText(/^Motivo/)).toBeInTheDocument();
    expect(dialog.getByRole("option", { name: "Rosa Mejía (P-000001)" })).toBeInTheDocument();
  });

  it("AW58: shows a skeleton with a spoken status while the guardians are read", () => {
    renderWithAdminI18n(<RefundRequestDialog {...props({ guardians: { kind: "loading" } })} />);

    expect(screen.getByText("Cargando los encargados del estudiante")).toBeInTheDocument();
    expect(screen.queryByLabelText(/Encargado que recibe/)).not.toBeInTheDocument();
  });

  it("AW58: tells a failed read of the guardians and offers to read them again", async () => {
    const user = userEvent.setup();
    const onRetry = vi.fn();
    renderWithAdminI18n(<RefundRequestDialog {...props({ guardians: { kind: "error", message: "No se pudieron cargar los encargados del estudiante.", onRetry } })} />);

    expect(screen.getByText("No se pudieron cargar los encargados del estudiante.")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Reintentar" }));
    expect(onRetry).toHaveBeenCalled();
  });

  it("AW58: says there is nobody to give the money back to when the student has no current guardian", () => {
    renderWithAdminI18n(<RefundRequestDialog {...props({ guardians: { kind: "ready", guardians: [] } })} />);

    expect(screen.getByText(/no tiene encargados vigentes/)).toBeInTheDocument();
    expect(screen.queryByLabelText(/Encargado que recibe/)).not.toBeInTheDocument();
  });

  it("AW58: shows the errors of the fields, the refusal of the server, and cannot be dismissed while it sends", () => {
    renderWithAdminI18n(
      <RefundRequestDialog
        {...props({
          fieldErrors: { amount: "Escriba el importe con punto decimal.", reason: "Escriba entre 20 y 500 caracteres." },
          form: formView({ alert: { message: "El monto es mayor que el saldo a favor disponible.", traceId: "01J8" }, submitting: true, liveMessage: "Enviando la solicitud de reembolso." }),
        })}
      />,
    );

    expect(screen.getByText("Escriba el importe con punto decimal.")).toBeInTheDocument();
    expect(screen.getByText("Escriba entre 20 y 500 caracteres.")).toBeInTheDocument();
    expect(screen.getByText("El monto es mayor que el saldo a favor disponible.")).toBeInTheDocument();
    expect(screen.getByText("Enviando la solicitud de reembolso.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Cancelar" })).toBeDisabled();
  });
});
