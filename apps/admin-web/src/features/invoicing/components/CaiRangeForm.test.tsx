import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { formView } from "../../../test/form-view.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { initialCaiRangeValues } from "../cai-range-form.ts";
import { CaiRangeForm, type CaiRangeFormProps } from "./CaiRangeForm.tsx";

// States. AW57, AW58: the registration form of a CAI range rendered with props alone. Loading: `form.submitting`, drawn by the submit button. Error:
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

    for (const label of [/^CAI/, /^Tipo de documento/, /^Código del establecimiento/, /^Código del punto de emisión/, /^Primer número autorizado/, /^Último número autorizado/, /^Fecha de autorización/, /^Fecha límite de emisión/]) {
      expect(screen.getByLabelText(label)).toBeRequired();
    }
    expect(screen.getByLabelText(/^Tipo de documento/)).toHaveValue("invoice");
    expect(screen.getByText(/Los formatos de estos datos son provisionales/)).toBeInTheDocument();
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

    await user.type(screen.getByLabelText(/^CAI/), "A");
    await user.selectOptions(screen.getByLabelText(/^Tipo de documento/), "receipt");
    await user.tab();
    await user.click(screen.getByRole("button", { name: "Cancelar" }));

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

  it("is the content of a page: no dialog, the fields in two columns from the medium width, and Cancelar and Registrar after them", () => {
    renderWithAdminI18n(<CaiRangeForm {...props()} />);

    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(screen.getByLabelText(/^CAI/).closest("[class*='md:grid-cols-2']")).not.toBeNull();
    const actions = screen.getByRole("button", { name: "Cancelar" }).parentElement;
    expect(actions).toContainElement(screen.getByRole("button", { name: "Registrar" }));
    expect(screen.getByRole("button", { name: "Registrar" })).toHaveAttribute("type", "submit");
  });

});

const FIELDS = [
  { label: "CAI", rule: /^Letras, números y guion, hasta 50 caracteres\.$/, note: /Código de Autorización de Impresión/ },
  { label: "Tipo de documento", rule: /^Elija el tipo de documento que autoriza el CAI\.$/, note: /un solo tipo de documento/ },
  { label: "Código del establecimiento", rule: /^Letras y números, hasta 10 caracteres; por ejemplo 001\.$/, note: /sede física registrada ante el SAR.*001.*uno por plantel.*autorización del SAR.*pendiente de validar/ },
  { label: "Código del punto de emisión", rule: /^Letras y números, hasta 10 caracteres; por ejemplo 001\.$/, note: /caja o terminal.*001.*segunda caja usa 002.*autorización del SAR.*pendiente de validar/ },
  { label: "Primer número autorizado", rule: /^Número entero mayor que cero\.$/, note: /primer número que el SAR autoriza/ },
  { label: "Último número autorizado", rule: /^Número entero, igual o mayor que el primero\.$/, note: /último número que el SAR autoriza.*de un solo número/ },
  { label: "Fecha de autorización", rule: /^Entre el 1 de enero de 2000 y el 31 de diciembre de 2100\.$/, note: /fecha en que el SAR autorizó/ },
  { label: "Fecha límite de emisión", rule: /^Debe ser posterior a la fecha de autorización\.$/, note: /deja de ser válido para emitir.*queden números sin usar/ },
] as const;

describe("the help of the fields of the registration", () => {
  it.each(FIELDS)("$label keeps its short rule visible and tied to the control, and explains itself behind an information button", async ({ label, rule, note }) => {
    const user = userEvent.setup();
    renderWithAdminI18n(<CaiRangeForm {...props()} />);

    const control = screen.getByLabelText(new RegExp(`^${label}`));
    expect(control).toHaveAccessibleDescription(rule);
    await user.click(screen.getByRole("button", { name: `Más información sobre ${label}` }));

    expect(await screen.findByRole("status")).toHaveTextContent(note);
    expect(control).toHaveAccessibleDescription(rule);
  });

  it("gives every one of the eight fields its information button", () => {
    renderWithAdminI18n(<CaiRangeForm {...props()} />);

    expect(screen.getAllByRole("button", { name: /^Más información sobre / })).toHaveLength(8);
  });

  it("opens the note with the keyboard and closes it with Escape without leaving the form", async () => {
    const user = userEvent.setup();
    const onClose = vi.fn();
    renderWithAdminI18n(<CaiRangeForm {...props({ onClose })} />);
    screen.getByRole("button", { name: "Más información sobre Código del establecimiento" }).focus();

    await user.keyboard("{Enter}");
    expect(await screen.findByRole("status")).toHaveTextContent(/sede física/);
    await user.keyboard("{Escape}");

    await waitFor(() => {
      expect(screen.queryByRole("status")).not.toBeInTheDocument();
    });
    expect(screen.getByLabelText(/^CAI/)).toBeInTheDocument();
    expect(onClose).not.toHaveBeenCalled();
  });
});
