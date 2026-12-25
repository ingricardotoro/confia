import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { invoiceVoidRequestBody } from "../../../shared/test-support/invoice-responses.ts";
import { formView } from "../../../test/form-view.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { ApproveInvoiceVoidDialog, RejectInvoiceVoidDialog } from "./InvoiceVoidDecisionDialogs.tsx";

// States. AW57, AW58: the two decision dialogs of a void request rendered with props alone. Loading: `form.submitting`, drawn by the dialog. Error: the alert of the failure the form
// holds. Empty does not apply: a dialog lists no data. Success: each restates the request it decides (the invoice, the reason and the words of whoever asked), so the decision is never
// blind; the approval asks for the word ANULAR before it enables.
const REQUEST = invoiceVoidRequestBody();

describe("ApproveInvoiceVoidDialog", () => {
  it("AW57: restates the invoice, the reason and the words of the request, says what approving does, and keeps the button disabled until ANULAR is typed", async () => {
    const user = userEvent.setup();
    const form = formView();
    renderWithAdminI18n(<ApproveInvoiceVoidDialog request={REQUEST} form={form} onClose={vi.fn()} />);

    const dialog = screen.getByRole("dialog", { name: "Anular la factura" });
    expect(within(dialog).getByText("001-002-01-00000007")).toBeInTheDocument();
    expect(within(dialog).getByText("Factura emitida por error")).toBeInTheDocument();
    expect(within(dialog).getByText(REQUEST.reasonText)).toBeInTheDocument();
    expect(within(dialog).getByText(/su número queda consumido y no se reutiliza/)).toBeInTheDocument();
    const confirm = within(dialog).getByRole("button", { name: "Anular la factura" });
    expect(confirm).toBeDisabled();
    await user.type(within(dialog).getByLabelText(/Para confirmar, escribir ANULAR/), "anular");
    expect(confirm).toBeDisabled();
    await user.clear(within(dialog).getByLabelText(/Para confirmar, escribir ANULAR/));
    await user.type(within(dialog).getByLabelText(/Para confirmar, escribir ANULAR/), "ANULAR");
    expect(confirm).toBeEnabled();
    await user.click(confirm);

    expect(form.onSubmit).toHaveBeenCalledTimes(1);
  });

  it("AW57: names the failure the form holds with its trace, and keeps the confirm button busy while it sends", () => {
    renderWithAdminI18n(
      <ApproveInvoiceVoidDialog
        request={REQUEST}
        form={formView({ submitting: true, liveMessage: "Anulando la factura.", alert: { message: "Quien emitió la factura no puede decidir su anulación.", traceId: "01J8Z4K2QF9P0X" } })}
        onClose={vi.fn()}
      />,
    );

    const dialog = screen.getByRole("dialog");
    expect(within(dialog).getByText("Quien emitió la factura no puede decidir su anulación.")).toBeInTheDocument();
    expect(within(dialog).getByText(/Identificador para soporte: 01J8Z4K2QF9P0X/)).toBeInTheDocument();
    expect(within(dialog).getByText("Anulando la factura.")).toBeInTheDocument();
    expect(within(dialog).getByRole("button", { name: /Anular la factura/ })).toHaveAttribute("aria-busy", "true");
  });
});

describe("RejectInvoiceVoidDialog", () => {
  it("AW57: restates the request, says that the invoice stays issued, asks for no reason and sends the form", async () => {
    const user = userEvent.setup();
    const form = formView();
    renderWithAdminI18n(<RejectInvoiceVoidDialog request={REQUEST} form={form} onClose={vi.fn()} />);

    const dialog = screen.getByRole("dialog", { name: "Rechazar la anulación" });
    expect(within(dialog).getByText(REQUEST.reasonText)).toBeInTheDocument();
    expect(within(dialog).getByText(/la factura sigue emitida/)).toBeInTheDocument();
    expect(within(dialog).queryByRole("textbox")).not.toBeInTheDocument();
    await user.click(within(dialog).getByRole("button", { name: "Rechazar anulación" }));

    expect(form.onSubmit).toHaveBeenCalledTimes(1);
  });

  it("AW57: names the failure the form holds", () => {
    renderWithAdminI18n(<RejectInvoiceVoidDialog request={REQUEST} form={formView({ alert: { message: "La solicitud ya fue decidida." } })} onClose={vi.fn()} />);

    expect(screen.getByText("La solicitud ya fue decidida.")).toBeInTheDocument();
  });
});
