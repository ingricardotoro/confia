import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { formView } from "../../../test/form-view.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { initialCaiRangeValues } from "../cai-range-form.ts";
import { CaiRangeForm, type CaiRangeFormProps } from "./CaiRangeForm.tsx";

// States. AW57, AW58: the registration form of a CAI range rendered with props alone. Loading: `form.submitting`, drawn by the dialog. Error:
// `fieldErrors` under each field. Empty does not apply: a form lists no data. Success: the empty form, with its eight labelled fields.
function props(override: Partial<CaiRangeFormProps> = {}): CaiRangeFormProps {
  return {
    values: initialCaiRangeValues(),
    fieldErrors: {},
    form: formView(),
    onChange: vi.fn(),
    onBlur: vi.fn(),
    onClose: vi.fn(),
    ...override,
  };
}

describe("CaiRangeForm", () => {
  it("shows the eight fields with a label each, all required, and says that the formats are provisional", () => {
    renderWithAdminI18n(<CaiRangeForm {...props()} />);

    const dialog = screen.getByRole("dialog", { name: "Registrar un rango CAI" });
    for (const label of [/^CAI/, /^Tipo de documento/, /^Código del establecimiento/, /^Código del punto de emisión/, /^Primer número autorizado/, /^Último número autorizado/, /^Fecha de autorización/, /^Fecha límite de emisión/]) {
      expect(within(dialog).getByLabelText(label)).toBeRequired();
    }
    expect(within(dialog).getByLabelText(/^Tipo de documento/)).toHaveValue("invoice");
    expect(within(dialog).getByText(/Los formatos de estos datos son provisionales/)).toBeInTheDocument();
  });

  it("offers the four document types", () => {
    renderWithAdminI18n(<CaiRangeForm {...props()} />);

    const select = screen.getByLabelText(/^Tipo de documento/);
    expect(within(select).getAllByRole("option").map((option) => option.textContent)).toEqual(["Factura", "Nota de crédito", "Nota de débito", "Recibo"]);
  });

  it("reports each change with the name of the field, the blur, and the close", async () => {
    const user = userEvent.setup();
    const handlers = { onChange: vi.fn(), onBlur: vi.fn(), onClose: vi.fn() };
    renderWithAdminI18n(<CaiRangeForm {...props(handlers)} />);
    const dialog = screen.getByRole("dialog");

    await user.type(within(dialog).getByLabelText(/^CAI/), "A");
    await user.selectOptions(within(dialog).getByLabelText(/^Tipo de documento/), "receipt");
    await user.tab();
    await user.click(within(dialog).getByRole("button", { name: "Cancelar" }));

    expect(handlers.onChange).toHaveBeenCalledWith("cai", "A");
    expect(handlers.onChange).toHaveBeenCalledWith("documentType", "receipt");
    expect(handlers.onBlur).toHaveBeenCalled();
    expect(handlers.onClose).toHaveBeenCalledTimes(1);
  });

  it("shows each error under its field and marks the field invalid", () => {
    renderWithAdminI18n(<CaiRangeForm {...props({ fieldErrors: { rangeFrom: "Estos números se traslapan.", issuanceDeadline: "La fecha límite debe ser posterior." } })} />);

    expect(screen.getByLabelText(/^Primer número autorizado/)).toBeInvalid();
    expect(screen.getByLabelText(/^Primer número autorizado/)).toHaveAccessibleDescription(/Estos números se traslapan/);
    expect(screen.getByLabelText(/^Fecha límite de emisión/)).toHaveAccessibleDescription(/La fecha límite debe ser posterior/);
    expect(screen.getByLabelText(/^CAI/)).not.toBeInvalid();
  });

  it("while it sends, the submit button waits and the live message says so", () => {
    renderWithAdminI18n(<CaiRangeForm {...props({ form: formView({ submitting: true, liveMessage: "Registrando el rango." }) })} />);

    expect(screen.getByRole("button", { name: /Registrar$/ })).toHaveAttribute("aria-busy", "true");
    expect(screen.getByText("Registrando el rango.")).toBeInTheDocument();
  });

  it("lists the errors in a summary after a failed submit", () => {
    renderWithAdminI18n(<CaiRangeForm {...props({ form: formView({ summary: [{ controlId: "cai-range-cai", message: "Este dato es obligatorio." }] }) })} />);

    expect(screen.getByRole("link", { name: "Este dato es obligatorio." })).toHaveAttribute("href", "#cai-range-cai");
  });
});
