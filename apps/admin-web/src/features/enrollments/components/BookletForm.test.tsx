import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { formView } from "../../../test/form-view.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { initialBookletValues } from "../enrollment-forms.ts";
import { BookletForm, type BookletFormProps } from "./BookletForm.tsx";

// States. AW57, AW58: the booklet form rendered with props alone. It loads nothing. Loading: `form.submitting`, drawn by the dialog.
// Error: `fieldErrors` under the field. Empty: an enrollment with no number starts empty. Success: the current number is shown.
function props(override: Partial<BookletFormProps> = {}): BookletFormProps {
  return {
    studentName: "Ana Pérez",
    values: initialBookletValues("T-2026/0457"),
    fieldErrors: {},
    form: formView(),
    onChange: vi.fn(),
    onBlur: vi.fn(),
    onClose: vi.fn(),
    ...override,
  };
}

describe("BookletForm", () => {
  it("AW57: shows the current number in a labelled, optional field and says that empty removes it", () => {
    renderWithAdminI18n(<BookletForm {...props()} />);

    const dialog = screen.getByRole("dialog", { name: "Cambiar talonario" });
    expect(dialog).toHaveAccessibleDescription(expect.stringContaining("Ana Pérez"));
    const field = screen.getByLabelText("Número de talonario");
    expect(field).toHaveValue("T-2026/0457");
    expect(field).not.toBeRequired();
    expect(field).toHaveAccessibleDescription(expect.stringContaining("quitar el número"));
  });

  it("AW57: starts empty for an enrollment with no number, and reports what is typed", async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    renderWithAdminI18n(<BookletForm {...props({ values: initialBookletValues(null), onChange })} />);

    await user.type(screen.getByLabelText("Número de talonario"), "7");

    expect(screen.getByLabelText("Número de talonario")).toHaveValue("");
    expect(onChange).toHaveBeenCalledWith("bookletNumber", "7");
  });

  it("AW58: shows the error under its field and the pending request", () => {
    renderWithAdminI18n(
      <BookletForm {...props({ fieldErrors: { bookletNumber: "Este dato es demasiado largo." }, form: formView({ submitting: true, liveMessage: "Guardando el talonario." }) })} />,
    );

    expect(screen.getByLabelText("Número de talonario")).toBeInvalid();
    expect(screen.getByLabelText("Número de talonario")).toHaveAccessibleDescription(expect.stringContaining("Este dato es demasiado largo."));
    expect(screen.getByText("Guardando el talonario.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /Guardar talonario/ })).toHaveAttribute("aria-busy", "true");
  });
});
