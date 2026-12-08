import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { formView } from "../../../test/form-view.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { initialAdjustmentValues } from "../adjustment-model.ts";
import { AdjustmentRequestForm, type AdjustmentRequestFormProps } from "./AdjustmentRequestForm.tsx";

// States. AW57, AW58: the request of an adjustment rendered with props alone. Loading: `form.submitting`, drawn by the dialog. Error: `fieldErrors` under
// each field and the alert of the failure the form holds. Empty does not apply: the form is opened from a charge, so it always has one. Success: the
// charge is named with what is outstanding on it as the list showed it, the fields are asked, and the form says that the adjustment does not return tax.
function props(override: Partial<AdjustmentRequestFormProps> = {}): AdjustmentRequestFormProps {
  return {
    values: initialAdjustmentValues(),
    fieldErrors: {},
    form: formView(),
    chargeLabel: "Mensualidad, 2027-02",
    outstanding: { amount: "1500.00", currency: "HNL" },
    onChange: vi.fn(),
    onBlur: vi.fn(),
    onClose: vi.fn(),
    ...override,
  };
}

describe("AdjustmentRequestForm", () => {
  it("AW57: names the charge and what is outstanding on it, and asks for the amount and the reason, both required", () => {
    renderWithAdminI18n(<AdjustmentRequestForm {...props()} />);

    const dialog = screen.getByRole("dialog", { name: "Solicitar ajuste" });
    expect(within(dialog).getByText("Cargo: Mensualidad, 2027-02")).toBeInTheDocument();
    expect(within(dialog).getByText("1,500.00 lempiras hondureños")).toBeInTheDocument();
    for (const label of [/^Monto del ajuste/, /^Motivo/]) expect(within(dialog).getByLabelText(label)).toBeRequired();
    expect(within(dialog).getByText(/sin pasar de lo que se debe del cargo/)).toBeInTheDocument();
    expect(within(dialog).getByText(/No reversa el impuesto/)).toBeInTheDocument();
    expect(within(dialog).getByRole("button", { name: "Enviar solicitud" })).toBeInTheDocument();
  });

  it("AW57: reports each change with the name of the field, and counts the characters of the reason", async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    const { rerender } = renderWithAdminI18n(<AdjustmentRequestForm {...props({ onChange })} />);
    const dialog = screen.getByRole("dialog");

    await user.type(within(dialog).getByLabelText(/^Monto del ajuste/), "5");

    expect(onChange).toHaveBeenCalledWith("amount", "5");

    rerender(<AdjustmentRequestForm {...props({ values: { ...initialAdjustmentValues(), reason: "Cobro duplicado" } })} />);
    expect(screen.getByText("15 de 500 caracteres")).toBeInTheDocument();
  });

  it("AW57: shows the error of each field in words, and the failure of the form with its trace", () => {
    renderWithAdminI18n(
      <AdjustmentRequestForm
        {...props({
          fieldErrors: { amount: "El monto no puede ser mayor que lo que aún se debe del cargo.", reason: "Escriba de 20 a 500 caracteres." },
          form: formView({ alert: { message: "El cargo está anulado y no debe nada, así que no admite ajustes.", traceId: "01J8Z4K2QF9P0X" } }),
        })}
      />,
    );

    const dialog = screen.getByRole("dialog");
    expect(within(dialog).getByText("El monto no puede ser mayor que lo que aún se debe del cargo.")).toBeInTheDocument();
    expect(within(dialog).getByLabelText(/^Monto del ajuste/)).toBeInvalid();
    expect(within(dialog).getByLabelText(/^Motivo/)).toBeInvalid();
    expect(within(dialog).getByText("El cargo está anulado y no debe nada, así que no admite ajustes.")).toBeInTheDocument();
    expect(within(dialog).getByText(/Identificador para soporte: 01J8Z4K2QF9P0X/)).toBeInTheDocument();
  });

  it("AW57: keeps the send button busy while the request is in flight", () => {
    renderWithAdminI18n(<AdjustmentRequestForm {...props({ form: formView({ submitting: true, liveMessage: "Enviando la solicitud." }) })} />);

    expect(screen.getByRole("button", { name: /Enviar solicitud/ })).toHaveAttribute("aria-busy", "true");
    expect(screen.getByText("Enviando la solicitud.")).toBeInTheDocument();
  });
});
