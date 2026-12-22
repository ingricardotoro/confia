import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { paymentBody } from "../../../test/contract-responses.ts";
import { formView } from "../../../test/form-view.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { IssueInvoiceDialog, type IssueInvoiceDialogProps } from "./IssueInvoiceDialog.tsx";

// States. AW57, AW58: the confirmation of the issuance of an invoice rendered with props alone. Loading: the submit button waits while the request is in flight.
// Error: the alert of a refusal and the summary of the fields come in through the form, and the missing emission point is told under its field. Empty does not
// apply: the dialog is only opened when there is at least one active emission point (the page says otherwise that there is none). Success: the dialog restates the
// payment, names the one emission point or asks to choose among several, says that the invoice cannot be undone and that its fiscal values are provisional.
const PAYMENT = paymentBody({ amount: { amount: "1265.00", currency: "HNL" }, studentCode: "EST-0042", receivedOn: "2026-11-20" });
const POINT_A = { value: "a", label: "Establecimiento 001, punto de emisión 002 (CAI G7H8J9-K1L2M3)" };
const POINT_B = { value: "b", label: "Establecimiento 003, punto de emisión 004 (CAI N4P5Q6-R7S8T9)" };

function props(override: Partial<IssueInvoiceDialogProps> = {}): IssueInvoiceDialogProps {
  return { payment: PAYMENT, emissionPoints: [POINT_A], emissionPoint: "a", form: formView(), onEmissionPointChange: vi.fn(), onEmissionPointBlur: vi.fn(), onClose: vi.fn(), ...override };
}

describe("IssueInvoiceDialog", () => {
  it("AW57: restates the payment and says what issuing does, that it cannot be undone and that its values are provisional", () => {
    renderWithAdminI18n(<IssueInvoiceDialog {...props()} />);

    const dialog = screen.getByRole("dialog", { name: "Emitir la factura del pago" });
    expect(within(dialog).getByText("EST-0042")).toBeInTheDocument();
    expect(within(dialog).getAllByText(/1,265\.00/).length).toBeGreaterThan(0);
    expect(within(dialog).getByText(/no se puede editar, borrar ni reemplazar/)).toBeInTheDocument();
    expect(within(dialog).getByText(/Se toma el siguiente número del rango/)).toBeInTheDocument();
    expect(within(dialog).getByText(/son provisionales hasta que el contador los valide/)).toBeInTheDocument();
  });

  it("AW57: names the only emission point as text, with nothing to choose, and sends the form when confirmed", async () => {
    const user = userEvent.setup();
    const form = formView();
    renderWithAdminI18n(<IssueInvoiceDialog {...props({ form })} />);

    expect(screen.getByText(POINT_A.label)).toBeInTheDocument();
    expect(screen.queryByRole("combobox")).not.toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Emitir factura" }));
    expect(form.onSubmit).toHaveBeenCalled();
  });

  it("AW57: asks to choose among several emission points, starting from none, and reports the choice", async () => {
    const user = userEvent.setup();
    const onEmissionPointChange = vi.fn();
    renderWithAdminI18n(<IssueInvoiceDialog {...props({ emissionPoints: [POINT_A, POINT_B], emissionPoint: "", onEmissionPointChange })} />);

    const select = screen.getByRole("combobox", { name: /Punto de emisión/ });
    expect(select).toHaveValue("");
    await user.selectOptions(select, POINT_B.label);

    expect(onEmissionPointChange).toHaveBeenCalledWith("b");
  });

  it("AW58: tells the missing choice under its field and the refusal of the server in an alert, and waits while it sends", () => {
    renderWithAdminI18n(
      <IssueInvoiceDialog
        {...props({
          emissionPoints: [POINT_A, POINT_B],
          emissionPoint: "",
          emissionPointError: "Este dato es obligatorio.",
          form: formView({ alert: { message: "No hay un rango CAI activo de facturas.", traceId: "01J8" }, submitting: true }),
        })}
      />,
    );

    expect(screen.getByText("Este dato es obligatorio.")).toBeInTheDocument();
    expect(screen.getByText("No hay un rango CAI activo de facturas.")).toBeInTheDocument();
    expect(screen.getByText(/Identificador para soporte: 01J8/)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /Emitir factura/ })).toHaveAttribute("aria-busy", "true");
  });
});
