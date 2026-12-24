import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { invoiceLine } from "../../../shared/test-support/invoice-responses.ts";
import { formView } from "../../../test/form-view.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { IssueCreditNoteDialog, type IssueCreditNoteDialogProps } from "./IssueCreditNoteDialog.tsx";

// States. AW57, AW58: the first step of a credit note rendered with props alone. Loading: the submit button waits while the step is in flight. Error: the summary and the alert come in
// through the form, and the refusal of an amount is told under its line. Empty does not apply: the dialog is only opened on an invoice with something left to credit. Success: each line
// with what is left to credit of it, the reasons of the catalog, the explanation that is required only for the reason Otro, and the provisional note.
const HNL = (amount: string) => ({ amount, currency: "HNL" as const });
const LINES = [
  invoiceLine({ lineNumber: 1, description: "Mensualidad", uncreditedTotal: HNL("1150.00") }),
  invoiceLine({ lineNumber: 2, description: "Matrícula", uncreditedTotal: HNL("300.00") }),
];
const REASONS = [
  { value: "amount_error", label: "Error en el monto" },
  { value: "other", label: "Otro (con explicación)" },
];

function props(override: Partial<IssueCreditNoteDialogProps> = {}): IssueCreditNoteDialogProps {
  return {
    invoiceNumber: "001-002-01-00000007",
    lines: LINES,
    values: { "line-1": "", "line-2": "", reason: "", reasonText: "" },
    errors: {},
    reasons: REASONS,
    form: formView(),
    onChange: vi.fn(),
    onBlur: vi.fn(),
    onClose: vi.fn(),
    ...override,
  };
}

describe("IssueCreditNoteDialog", () => {
  it("AW57: names the invoice and shows each line with what is left to credit of it, as the server sent it", () => {
    renderWithAdminI18n(<IssueCreditNoteDialog {...props()} />);

    const dialog = screen.getByRole("dialog", { name: "Emitir una nota de crédito" });
    expect(within(dialog).getByText("001-002-01-00000007")).toBeInTheDocument();
    expect(within(dialog).getAllByText(/1,150\.00/).length).toBeGreaterThan(0);
    expect(within(dialog).getAllByText(/300\.00/).length).toBeGreaterThan(0);
    expect(within(dialog).getByRole("textbox", { name: /Importe a acreditar de la línea 2: Matrícula/ })).toBeInTheDocument();
    expect(within(dialog).getByText(/provisionales hasta que el contador los valide/)).toBeInTheDocument();
  });

  it("AW57: copies the text of what is left into the line when the person takes it all, and reports the typing", async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    renderWithAdminI18n(<IssueCreditNoteDialog {...props({ onChange })} />);

    await user.click(screen.getByRole("button", { name: "Acreditar todo lo pendiente de la línea 2" }));
    expect(onChange).toHaveBeenCalledWith("line-2", "300.00");
    await user.type(screen.getByRole("textbox", { name: /línea 1/ }), "5");
    expect(onChange).toHaveBeenCalledWith("line-1", "5");
  });

  it("AW57: offers the reasons, asks for the explanation only with Otro, and sends the form when confirmed", async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    const form = formView();
    const { rerender } = renderWithAdminI18n(<IssueCreditNoteDialog {...props({ onChange, form })} />);
    const reason = screen.getByRole("combobox", { name: /^Motivo/ });

    await user.selectOptions(reason, "other");
    expect(onChange).toHaveBeenCalledWith("reason", "other");
    expect(screen.getByRole("textbox", { name: /^Explicación/ })).not.toBeRequired();
    rerender(<IssueCreditNoteDialog {...props({ onChange, form, values: { "line-1": "", "line-2": "", reason: "other", reasonText: "" } })} />);
    expect(screen.getByRole("textbox", { name: /^Explicación/ })).toBeRequired();
    await user.click(screen.getByRole("button", { name: "Revisar la nota de crédito" }));
    expect(form.onSubmit).toHaveBeenCalled();
  });

  it("AW58: tells the refusal of an amount under its line, the alert of the form, and waits while it is in flight", () => {
    renderWithAdminI18n(
      <IssueCreditNoteDialog
        {...props({
          errors: { "line-2": "El importe supera lo que le queda por acreditar a esta línea." },
          form: formView({ submitting: true, alert: { message: "No se pudo preparar." }, liveMessage: "Preparando la revisión." }),
        })}
      />,
    );

    expect(screen.getByText("El importe supera lo que le queda por acreditar a esta línea.")).toBeInTheDocument();
    expect(screen.getByRole("textbox", { name: /línea 2/ })).toHaveAttribute("aria-invalid", "true");
    expect(screen.getByText("No se pudo preparar.")).toBeInTheDocument();
    expect(screen.getByText("Preparando la revisión.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /Revisar la nota de crédito/ })).toHaveAttribute("aria-busy", "true");
  });

  it("AW57: shows a line with no bound from the server without the bound and without the button to take it all", () => {
    renderWithAdminI18n(<IssueCreditNoteDialog {...props({ lines: [invoiceLine({ uncreditedTotal: undefined })] })} />);

    expect(screen.queryByRole("button", { name: /Acreditar todo lo pendiente/ })).not.toBeInTheDocument();
  });
});
