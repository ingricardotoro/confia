import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { formView } from "../../../test/form-view.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { initialManualChargeValues } from "../manual-charge-model.ts";
import { ManualChargeRequestForm, type ManualChargeRequestFormProps } from "./ManualChargeRequestForm.tsx";

// States. AW57, AW58: the request of a manual charge rendered with props alone. Loading: `form.submitting`, drawn by the dialog. Error: `fieldErrors` under
// each field, the alert of the failure the form holds, and the failure of the concepts with its retry. Empty: no active concept to charge. Success: the
// fields are asked, the student is named, and the form says that the tax and the total are the system's to compute.
const CONCEPTS = [{ value: "c1", label: "Reposición de carné" }];

function props(override: Partial<ManualChargeRequestFormProps> = {}): ManualChargeRequestFormProps {
  return {
    values: initialManualChargeValues(),
    fieldErrors: {},
    form: formView(),
    studentLabel: "Aguilar, Ana (E-000001)",
    conceptOptions: CONCEPTS,
    noConcepts: false,
    onChange: vi.fn(),
    onBlur: vi.fn(),
    onClose: vi.fn(),
    ...override,
  };
}

describe("ManualChargeRequestForm", () => {
  it("AW57: names the student and asks for the concept, the currency, the amount, the month, the due date and the reason, all required", () => {
    renderWithAdminI18n(<ManualChargeRequestForm {...props()} />);

    const dialog = screen.getByRole("dialog", { name: "Solicitar cargo manual" });
    expect(within(dialog).getByText("Estudiante: Aguilar, Ana (E-000001)")).toBeInTheDocument();
    for (const label of [/^Concepto/, /^Moneda/, /^Monto base/, /^Mes del cargo/, /^Vence/, /^Motivo/]) expect(within(dialog).getByLabelText(label)).toBeRequired();
    expect(within(dialog).getByText(/Debe estar entre el primer día del mes del cargo y 28 días después de su último día/)).toBeInTheDocument();
    expect(within(dialog).getByText(/los calcula el sistema/)).toBeInTheDocument();
    expect(within(dialog).getByRole("button", { name: "Enviar solicitud" })).toBeInTheDocument();
  });

  it("AW57: reports each change with the name of the field, and counts the characters of the reason", async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    const { rerender } = renderWithAdminI18n(<ManualChargeRequestForm {...props({ onChange })} />);
    const dialog = screen.getByRole("dialog");

    await user.selectOptions(within(dialog).getByLabelText(/^Concepto/), "Reposición de carné");
    await user.selectOptions(within(dialog).getByLabelText(/^Moneda/), "Dólares (USD)");
    await user.type(within(dialog).getByLabelText(/^Monto base/), "5");
    await user.type(within(dialog).getByLabelText(/^Mes del cargo/), "2027-02-01");

    expect(onChange).toHaveBeenCalledWith("paymentConceptId", "c1");
    expect(onChange).toHaveBeenCalledWith("currency", "USD");
    expect(onChange).toHaveBeenCalledWith("amount", "5");
    expect(onChange).toHaveBeenCalledWith("periodStart", "2027-02-01");

    rerender(<ManualChargeRequestForm {...props({ values: { ...initialManualChargeValues(), reason: "Perdió su carné" } })} />);
    expect(screen.getByText("15 de 500 caracteres")).toBeInTheDocument();
  });

  it("AW57: shows the error of each field in words, and the failure of the form with its trace", () => {
    renderWithAdminI18n(
      <ManualChargeRequestForm
        {...props({
          fieldErrors: { amount: "El importe debe ser mayor que cero.", reason: "Escriba de 20 a 500 caracteres." },
          form: formView({ alert: { message: "El estudiante no tiene matrícula en su institución.", traceId: "01J8Z4K2QF9P0X" } }),
        })}
      />,
    );

    const dialog = screen.getByRole("dialog");
    expect(within(dialog).getByText("El importe debe ser mayor que cero.")).toBeInTheDocument();
    expect(within(dialog).getByLabelText(/^Monto base/)).toBeInvalid();
    expect(within(dialog).getByLabelText(/^Motivo/)).toBeInvalid();
    expect(within(dialog).getByText("El estudiante no tiene matrícula en su institución.")).toBeInTheDocument();
    expect(within(dialog).getByText(/Identificador para soporte: 01J8Z4K2QF9P0X/)).toBeInTheDocument();
  });

  it("AW57: says there is no active concept, and offers to retry a failed lookup", async () => {
    const user = userEvent.setup();
    const onRetry = vi.fn();
    renderWithAdminI18n(<ManualChargeRequestForm {...props({ conceptOptions: [], noConcepts: true, lookupFailure: { onRetry } })} />);

    expect(screen.getByText(/No hay conceptos activos en el catálogo/)).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Reintentar" }));
    expect(onRetry).toHaveBeenCalled();
  });

  it("AW57: keeps the send button busy while the request is in flight", () => {
    renderWithAdminI18n(<ManualChargeRequestForm {...props({ form: formView({ submitting: true, liveMessage: "Enviando la solicitud." }) })} />);

    expect(screen.getByRole("button", { name: /Enviar solicitud/ })).toHaveAttribute("aria-busy", "true");
    expect(screen.getByText("Enviando la solicitud.")).toBeInTheDocument();
  });
});
