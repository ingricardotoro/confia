import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { decidedVoidRequestBody, invoiceVoidRequestBody } from "../../../shared/test-support/invoice-responses.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { InvoiceVoidPanel, type InvoiceVoidActions } from "./InvoiceVoidPanel.tsx";

// States. AW57, AW58: what the invoice says of its void, rendered with props alone. Loading, error and empty do not apply: the invoice container decides them before drawing the
// panel, and a panel with nothing to say and nothing to do draws nothing. Success: a voided invoice says so; the latest request is shown with its state and a note on who must decide
// it; each action is present only when it is given.
const NO_ACTIONS: InvoiceVoidActions = { isRequester: false, isIssuer: false };

describe("InvoiceVoidPanel", () => {
  it("AW57: draws nothing when the invoice has no request, is not voided and the person may not ask", () => {
    const { container } = renderWithAdminI18n(<InvoiceVoidPanel status="issued" request={undefined} actions={NO_ACTIONS} />);

    expect(container).toBeEmptyDOMElement();
  });

  it("AW57: offers «Solicitar anulación» on an invoice with no request, and says that nobody asked", async () => {
    const user = userEvent.setup();
    const onRequest = vi.fn();
    renderWithAdminI18n(<InvoiceVoidPanel status="issued" request={undefined} actions={{ ...NO_ACTIONS, onRequest }} />);

    expect(screen.getByText(/no tiene solicitudes de anulación/)).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Solicitar anulación" }));

    expect(onRequest).toHaveBeenCalledTimes(1);
  });

  it("AW57: shows a pending request with its deadline and its actions, and opens the request from its link", async () => {
    const user = userEvent.setup();
    const onApprove = vi.fn();
    const onReject = vi.fn();
    const onViewRequest = vi.fn();
    const request = invoiceVoidRequestBody({ id: "00000000-0000-4000-8000-0000000f0001" });
    renderWithAdminI18n(
      <InvoiceVoidPanel status="issued" request={request} actions={{ ...NO_ACTIONS, onApprove, onReject, onViewRequest, requestHref: "/invoicing/void-requests/x" }} />,
    );

    expect(screen.getByText("Pendiente de decisión")).toBeInTheDocument();
    expect(screen.getByText(/Hay una solicitud de anulación pendiente. Vence el/)).toBeInTheDocument();
    expect(screen.getByText("La factura se emitió con el receptor equivocado")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Aprobar" }));
    await user.click(screen.getByRole("button", { name: "Rechazar" }));
    await user.click(screen.getByRole("link", { name: "Ver la solicitud de anulación" }));

    expect(onApprove).toHaveBeenCalledTimes(1);
    expect(onReject).toHaveBeenCalledTimes(1);
    expect(onViewRequest).toHaveBeenCalledTimes(1);
  });

  it("AW57: says that another person must decide to who asked and to who issued the invoice, and offers them no decision", () => {
    const request = invoiceVoidRequestBody();
    const { unmount } = renderWithAdminI18n(<InvoiceVoidPanel status="issued" request={request} actions={{ ...NO_ACTIONS, isRequester: true }} />);
    expect(screen.getByText("Usted hizo esta solicitud, así que otra persona debe decidirla.")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Aprobar" })).not.toBeInTheDocument();
    unmount();

    renderWithAdminI18n(<InvoiceVoidPanel status="issued" request={request} actions={{ ...NO_ACTIONS, isIssuer: true }} />);
    expect(screen.getByText("Usted emitió esta factura, así que otra persona debe decidir su anulación.")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Rechazar" })).not.toBeInTheDocument();
  });

  it("AW57: says that a voided invoice is voided and shows its approved request with the decision", () => {
    renderWithAdminI18n(<InvoiceVoidPanel status="voided" request={decidedVoidRequestBody("APPROVED")} actions={NO_ACTIONS} />);

    expect(screen.getByText(/Esta factura está anulada. Su número queda consumido y no se reutiliza/)).toBeInTheDocument();
    const panel = within(screen.getByRole("region", { name: "Anulación" }));
    // The state in the badge and the outcome of the decision, both in words.
    expect(panel.getAllByText("Aprobada")).toHaveLength(2);
  });

  it("AW57: says that a voided invoice is voided even when its request is not in the answer, and offers no request", () => {
    renderWithAdminI18n(<InvoiceVoidPanel status="voided" request={undefined} actions={NO_ACTIONS} />);

    expect(screen.getByText(/Esta factura está anulada/)).toBeInTheDocument();
    expect(screen.queryByText(/no tiene solicitudes de anulación/)).not.toBeInTheDocument();
  });

  it("AW57: says that a rejected or an expired request left the invoice issued", () => {
    const { unmount } = renderWithAdminI18n(<InvoiceVoidPanel status="issued" request={decidedVoidRequestBody("REJECTED")} actions={NO_ACTIONS} />);
    expect(screen.getByText("La última solicitud de anulación fue rechazada. La factura sigue emitida.")).toBeInTheDocument();
    unmount();

    renderWithAdminI18n(<InvoiceVoidPanel status="issued" request={invoiceVoidRequestBody({ status: "EXPIRED" })} actions={NO_ACTIONS} />);
    expect(screen.getByText(/venció sin decisión/)).toBeInTheDocument();
  });
});
