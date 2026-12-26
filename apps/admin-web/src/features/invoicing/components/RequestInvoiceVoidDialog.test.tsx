import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { formView } from "../../../test/form-view.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { RequestInvoiceVoidDialog, type RequestInvoiceVoidDialogProps } from "./RequestInvoiceVoidDialog.tsx";

// States. AW57, AW58: the request to void an invoice rendered with props alone. Loading: `form.submitting`, drawn by the dialog. Error: the error of each field and the alert of the
// failure the form holds. Empty does not apply: a dialog lists no data. Success: the invoice, the four reasons of the catalog, the explanation with its bounds, what the request does and
// does not do, and that the rules are provisional.
const REASONS = [
  { value: "receiver_data_error", label: "Datos del receptor incorrectos" },
  { value: "other", label: "Otro" },
];

function props(override: Partial<RequestInvoiceVoidDialogProps> = {}): RequestInvoiceVoidDialogProps {
  return {
    invoiceNumber: "001-002-01-00000007",
    values: { reason: "", reasonText: "" },
    errors: {},
    reasons: REASONS,
    form: formView(),
    onChange: vi.fn(),
    onBlur: vi.fn(),
    onClose: vi.fn(),
    ...override,
  };
}

describe("RequestInvoiceVoidDialog", () => {
  it("AW57: shows the invoice, asks for a reason and for the words of the person, and says that another person decides and that the rules are provisional", () => {
    renderWithAdminI18n(<RequestInvoiceVoidDialog {...props()} />);

    const dialog = screen.getByRole("dialog", { name: "Solicitar la anulación de la factura" });
    expect(within(dialog).getByText("001-002-01-00000007")).toBeInTheDocument();
    expect(within(dialog).getByRole("combobox", { name: /Motivo/ })).toBeRequired();
    expect(within(dialog).getByRole("textbox", { name: /Explicación/ })).toBeRequired();
    expect(within(dialog).getByText(/De 20 a 500 caracteres/)).toBeInTheDocument();
    // Every invoicing:read holder reads the explanation (owner decision), so the form asks to keep personal data out of it.
    expect(within(dialog).getByText(/No escriba datos personales del estudiante/)).toBeInTheDocument();
    expect(within(dialog).getByText(/Si otra persona la aprueba dentro de las 72 horas/)).toBeInTheDocument();
    expect(within(dialog).getByText(/provisionales hasta que el contador las valide/)).toBeInTheDocument();
    expect(within(dialog).getByRole("button", { name: "Solicitar anulación" })).toBeInTheDocument();
  });

  it("AW57: reports what is chosen and typed, and the end of each edit", async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    const onBlur = vi.fn();
    renderWithAdminI18n(<RequestInvoiceVoidDialog {...props({ onChange, onBlur })} />);

    await user.selectOptions(screen.getByRole("combobox", { name: /Motivo/ }), "Otro");
    await user.type(screen.getByRole("textbox", { name: /Explicación/ }), "N");
    await user.tab();

    expect(onChange).toHaveBeenCalledWith("reason", "other");
    expect(onChange).toHaveBeenCalledWith("reasonText", "N");
    expect(onBlur).toHaveBeenCalledWith("reasonText");
  });

  it("AW57: shows the error of each field in words, and the failure the form holds with its trace while it waits", () => {
    renderWithAdminI18n(
      <RequestInvoiceVoidDialog
        {...props({
          errors: { reason: "Este dato es obligatorio.", reasonText: "Escriba de 20 a 500 caracteres." },
          form: formView({ submitting: true, liveMessage: "Solicitando la anulación.", alert: { message: "La factura ya tiene una solicitud pendiente.", traceId: "01J8Z4K2QF9P0X" } }),
        })}
      />,
    );

    expect(screen.getByRole("combobox", { name: /Motivo/ })).toBeInvalid();
    expect(screen.getByRole("textbox", { name: /Explicación/ })).toBeInvalid();
    expect(screen.getByText("Escriba de 20 a 500 caracteres.")).toBeInTheDocument();
    expect(screen.getByText("La factura ya tiene una solicitud pendiente.")).toBeInTheDocument();
    expect(screen.getByText(/Identificador para soporte: 01J8Z4K2QF9P0X/)).toBeInTheDocument();
    expect(screen.getByText("Solicitando la anulación.")).toBeInTheDocument();
  });
});
