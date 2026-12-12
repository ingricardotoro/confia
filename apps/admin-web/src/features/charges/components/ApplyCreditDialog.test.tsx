import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { creditLine, currencyCredit } from "../../../test/contract-responses.ts";
import { formView } from "../../../test/form-view.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { ApplyCreditDialog } from "./ApplyCreditDialog.tsx";

// States. AW57, AW58: the confirmation of the application of credit rendered with props alone. Loading: the submit button waits and the dialog says what it
// is doing while the request is in flight. Error: the alert of a refusal comes in through the form. Empty: a preview with no charge says so and offers to
// close. Success: the amounts and the charges that would receive the credit, in the order and with the figures of the server.
const SECOND = creditLine({ chargeId: "00000000-0000-4000-8000-0000000d0002", conceptName: "Matrícula", periodLabel: "2027-03", dueOn: null, amount: { amount: "200.00", currency: "HNL" } });

describe("ApplyCreditDialog", () => {
  it("AW57: restates the amounts and lists the charges that would receive the credit, in the order the server sent them", async () => {
    const user = userEvent.setup();
    const form = formView();
    renderWithAdminI18n(<ApplyCreditDialog credit={currencyCredit({ preview: [creditLine(), SECOND] })} form={form} onClose={vi.fn()} />);

    const dialog = within(screen.getByRole("dialog", { name: "Aplicar saldo a favor" }));
    expect(dialog.getByText("Monto a aplicar")).toBeInTheDocument();
    const rows = dialog.getAllByRole("row").slice(1);
    expect(rows).toHaveLength(2);
    expect(within(rows[0] as HTMLElement).getByText("Mensualidad")).toBeInTheDocument();
    expect(within(rows[0] as HTMLElement).getAllByText(/300\.00/).length).toBeGreaterThan(0);
    expect(within(rows[1] as HTMLElement).getByText("Matrícula")).toBeInTheDocument();
    expect(within(rows[1] as HTMLElement).getByText("Sin dato")).toBeInTheDocument();
    await user.click(dialog.getByRole("button", { name: "Aplicar saldo a favor" }));
    expect(form.onSubmit).toHaveBeenCalled();
  });

  it("AW58: tells the refusal of the server and waits while it sends", () => {
    renderWithAdminI18n(
      <ApplyCreditDialog credit={currencyCredit()} form={formView({ alert: { message: "No hay saldo a favor que aplicar.", traceId: "01J8" }, submitting: true, liveMessage: "Aplicando el saldo a favor…" })} onClose={vi.fn()} />,
    );

    expect(screen.getByText("No hay saldo a favor que aplicar.")).toBeInTheDocument();
    expect(screen.getByText("Aplicando el saldo a favor…")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Cancelar" })).toBeDisabled();
  });

  it("AW58: says that no charge is open when the preview is empty, and offers to close", async () => {
    const user = userEvent.setup();
    const onClose = vi.fn();
    renderWithAdminI18n(<ApplyCreditDialog credit={currencyCredit({ preview: [] })} form={formView()} onClose={onClose} />);

    expect(screen.getAllByText(/no tiene cargos abiertos/).length).toBeGreaterThan(0);
    await user.click(within(screen.getByRole("table")).getByRole("button", { name: "Cancelar" }));
    expect(onClose).toHaveBeenCalled();
  });
});
