import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { creditNoteSummary, decidedVoidRequestBody, invoiceBody, invoiceLine, invoiceVoidRequestBody } from "../../../shared/test-support/invoice-responses.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { InvoiceDetailView, type InvoiceDetailViewProps } from "./InvoiceDetailView.tsx";

// States. AW57, AW58: one invoice rendered with props alone. Loading: a skeleton with the shape of the page and a polite status. Error: title, description
// and a retry. Blocked: an invoice that is not in this institution or not the person, or a missing permission, with the way back and no retry. Empty does
// not apply: an invoice always has at least one line and its totals. Success: an invoice with a taxed line and an exempt one, the just-issued notice, and the
// fiscal format said to be provisional.
function props(override: Partial<InvoiceDetailViewProps> = {}): InvoiceDetailViewProps {
  return { state: { kind: "ready", invoice: invoiceBody() }, backHref: "/payments", onBack: vi.fn(), onViewPayment: vi.fn(), creditNoteHrefOf: (note) => `/invoicing/credit-notes/${note.id}`, onViewCreditNote: vi.fn(), ...override };
}

describe("InvoiceDetailView", () => {
  it("AW57: shows the number as the title, the status in text and the provisional note", () => {
    renderWithAdminI18n(<InvoiceDetailView {...props()} />);

    expect(screen.getByRole("heading", { level: 2, name: "001-002-01-00000001" })).toBeInTheDocument();
    expect(screen.getAllByText("Emitida").length).toBeGreaterThan(0);
    expect(screen.getByText("Formato fiscal provisional")).toBeInTheDocument();
  });

  it("AW57: shows an exempt line as Exento and a taxed one with its rate", () => {
    const lines = [invoiceLine(), invoiceLine({ lineNumber: 2, chargeId: "00000000-0000-4000-8000-000000c10002", description: "Matrícula", taxRatePercent: null })];
    renderWithAdminI18n(<InvoiceDetailView {...props({ state: { kind: "ready", invoice: invoiceBody({ lines }) } })} />);

    const table = screen.getByRole("table", { name: "Líneas de la factura" });
    expect(within(table).getByText("Exento")).toBeInTheDocument();
    expect(within(table).getByText("15.0000 %")).toBeInTheDocument();
  });

  it("AW57: shows the notice of an invoice just issued in a polite region", () => {
    renderWithAdminI18n(<InvoiceDetailView {...props({ notice: { tone: "success", message: "Se emitió la factura 001-002-01-00000001." } })} />);

    expect(screen.getByText("Se emitió la factura 001-002-01-00000001.").closest("[aria-live='polite']")).not.toBeNull();
  });

  it("AW57: says that the receiver has an RTN without showing it", () => {
    renderWithAdminI18n(<InvoiceDetailView {...props({ state: { kind: "ready", invoice: invoiceBody({ receiverHasRtn: true }) } })} />);

    expect(screen.getByText("Registrado en la factura (no se muestra aquí)")).toBeInTheDocument();
  });

  it("AW57: opens the payment it came from", async () => {
    const user = userEvent.setup();
    const onViewPayment = vi.fn();
    renderWithAdminI18n(<InvoiceDetailView {...props({ onViewPayment })} />);

    await user.click(screen.getByRole("button", { name: "Ver el pago de origen" }));

    expect(onViewPayment).toHaveBeenCalledWith("00000000-0000-4000-8000-0000000d0001");
  });

  it("AW57: shows the loading state as a skeleton with a polite status", () => {
    renderWithAdminI18n(<InvoiceDetailView {...props({ state: { kind: "loading" } })} />);

    expect(screen.getByRole("region", { name: "Factura" })).toHaveAttribute("aria-busy", "true");
    expect(screen.getByRole("status")).toHaveTextContent("Cargando la factura.");
  });

  it("AW57: shows the error state with its retry", async () => {
    const user = userEvent.setup();
    const onRetry = vi.fn();
    renderWithAdminI18n(<InvoiceDetailView {...props({ state: { kind: "error", title: "No se pudo cargar la factura", description: "Intente de nuevo.", onRetry } })} />);

    await user.click(screen.getByRole("button", { name: "Reintentar" }));

    expect(onRetry).toHaveBeenCalled();
  });

  it("AW57: shows a blocked state with the way back and no retry", () => {
    renderWithAdminI18n(<InvoiceDetailView {...props({ state: { kind: "blocked", title: "No encontramos esta factura", description: "No existe." } })} />);

    expect(screen.getByText("No encontramos esta factura")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Volver a los pagos" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Reintentar" })).not.toBeInTheDocument();
  });

  it("offers «Emitir nota de crédito» only when the container passes the action, and calls it", async () => {
    const user = userEvent.setup();
    const onIssueCreditNote = vi.fn();
    const { unmount } = renderWithAdminI18n(<InvoiceDetailView {...props()} />);
    expect(screen.queryByRole("button", { name: "Emitir nota de crédito" })).not.toBeInTheDocument();
    unmount();

    renderWithAdminI18n(<InvoiceDetailView {...props({ onIssueCreditNote })} />);
    await user.click(screen.getByRole("button", { name: "Emitir nota de crédito" }));

    expect(onIssueCreditNote).toHaveBeenCalledOnce();
  });

  it("shows the empty state of the credit notes, with the way forward, when the invoice has none", () => {
    renderWithAdminI18n(<InvoiceDetailView {...props({ onIssueCreditNote: vi.fn() })} />);

    expect(screen.getByText("Esta factura no tiene notas de crédito")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Emitir la primera nota de crédito" })).toBeInTheDocument();
  });

  it("lists the credit notes of the invoice when it has them", () => {
    const creditNotes = [creditNoteSummary({ number: "001-002-03-00000001" }), creditNoteSummary({ number: "001-002-03-00000002", reason: "other" })];
    renderWithAdminI18n(<InvoiceDetailView {...props({ state: { kind: "ready", invoice: invoiceBody({ status: "credited", creditNotes }) } })} />);

    const table = screen.getByRole("table", { name: "Notas de crédito de la factura" });
    expect(within(table).getAllByRole("row")).toHaveLength(3);
    expect(within(table).getByText("Otro (con explicación)")).toBeInTheDocument();
  });

  it("shows nothing about the void of an invoice nobody asked to void when no action is given, and the rest of the page as it was", () => {
    renderWithAdminI18n(<InvoiceDetailView {...props()} />);

    expect(screen.queryByRole("region", { name: "Anulación" })).not.toBeInTheDocument();
    expect(screen.getByRole("heading", { level: 3, name: "Notas de crédito" })).toBeInTheDocument();
  });

  it("shows the latest request to void the invoice with its state, and the actions the container gives", async () => {
    const user = userEvent.setup();
    const onRequest = vi.fn();
    renderWithAdminI18n(
      <InvoiceDetailView {...props({ voidActions: { onRequest, isRequester: false, isIssuer: false } })} />,
    );

    await user.click(screen.getByRole("button", { name: "Solicitar anulación" }));

    expect(onRequest).toHaveBeenCalledOnce();
  });

  it("shows a pending request and, on a voided invoice, its voided state", () => {
    const { unmount } = renderWithAdminI18n(
      <InvoiceDetailView {...props({ state: { kind: "ready", invoice: invoiceBody({ voidRequest: invoiceVoidRequestBody() }) } })} />,
    );
    expect(screen.getByText("Pendiente de decisión")).toBeInTheDocument();
    unmount();

    renderWithAdminI18n(
      <InvoiceDetailView {...props({ state: { kind: "ready", invoice: invoiceBody({ status: "voided", voidRequest: decidedVoidRequestBody("APPROVED") }) } })} />,
    );
    expect(screen.getByText(/Esta factura está anulada/)).toBeInTheDocument();
    expect(screen.getAllByText("Anulada").length).toBeGreaterThan(0);
  });
});
