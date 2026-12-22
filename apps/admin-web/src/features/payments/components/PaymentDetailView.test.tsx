import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { paymentBody } from "../../../test/contract-responses.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { PaymentDetailView, type PaymentDetailViewProps } from "./PaymentDetailView.tsx";

// States. AW57, AW58: one payment rendered with props alone. Loading: skeleton with a polite status. Error: title, description and a retry. Blocked: a payment
// that is not the person or a missing permission, with no retry. Empty does not apply: a payment always has its data. Success: a confirmed payment with its
// allocations, a declared transfer with the decision actions, and a rejected one with its note.
const DECLARED = paymentBody({ method: "BANK_TRANSFER", status: "declared", reference: "AB1234", allocations: [] });

function props(override: Partial<PaymentDetailViewProps> = {}): PaymentDetailViewProps {
  return { state: { kind: "ready", payment: paymentBody() }, backHref: "/payments", onBack: vi.fn(), onViewStatement: vi.fn(), ...override };
}

describe("PaymentDetailView", () => {
  it("AW57: shows a confirmed payment with its allocations and no decision actions", () => {
    renderWithAdminI18n(<PaymentDetailView {...props()} />);

    expect(screen.getByRole("heading", { level: 2, name: /Pago del/ })).toBeInTheDocument();
    expect(screen.getByRole("table", { name: /Cargos a los que se aplicó el pago/ })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Confirmar" })).not.toBeInTheDocument();
  });

  it("AW57: offers Confirm and Reject on a declared transfer, says it changed nothing, and shows no allocations", async () => {
    const user = userEvent.setup();
    const onConfirm = vi.fn();
    const onReject = vi.fn();
    renderWithAdminI18n(<PaymentDetailView {...props({ state: { kind: "ready", payment: DECLARED }, onConfirm, onReject })} />);

    expect(screen.getByText(/Esta transferencia está pendiente de confirmación/)).toBeInTheDocument();
    expect(screen.queryByRole("table")).not.toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Confirmar" }));
    await user.click(screen.getByRole("button", { name: "Rechazar" }));
    expect(onConfirm).toHaveBeenCalled();
    expect(onReject).toHaveBeenCalled();
  });

  it("AW57: says that a rejected transfer left nothing in the ledger", () => {
    const rejected = paymentBody({
      method: "BANK_TRANSFER",
      status: "rejected",
      allocations: [],
      decision: { id: "00000000-0000-4000-8000-0000000f0001", kind: "rejected", reason: "Referencia inexistente en el banco", decidedAt: "2026-11-20T15:00:00Z", decidedBy: "00000000-0000-4000-8000-0000000000a2" },
    });
    renderWithAdminI18n(<PaymentDetailView {...props({ state: { kind: "ready", payment: rejected } })} />);

    expect(screen.getByText(/Esta transferencia fue rechazada/)).toBeInTheDocument();
  });

  it("AW58: shows a skeleton with a polite status while it loads", () => {
    renderWithAdminI18n(<PaymentDetailView {...props({ state: { kind: "loading" } })} />);

    expect(screen.getByRole("status")).toHaveTextContent("Cargando el pago.");
    expect(screen.getByRole("link", { name: /Volver a los pagos/ })).toBeInTheDocument();
  });

  it("AW58: tells the failure with a retry, and a blocked payment without one", async () => {
    const user = userEvent.setup();
    const onRetry = vi.fn();
    const { unmount } = renderWithAdminI18n(<PaymentDetailView {...props({ state: { kind: "error", title: "No se pudo cargar el pago", description: "Sin conexión.", onRetry } })} />);

    await user.click(screen.getByRole("button", { name: /Reintentar/ }));
    expect(onRetry).toHaveBeenCalled();
    unmount();

    renderWithAdminI18n(<PaymentDetailView {...props({ state: { kind: "blocked", title: "No encontramos este pago", description: "No existe." } })} />);
    expect(screen.getByText("No encontramos este pago")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Reintentar/ })).not.toBeInTheDocument();
  });

  it("AW57: offers Emitir factura on a confirmed payment when the state says it may be issued, and reports the press", async () => {
    const user = userEvent.setup();
    const onIssue = vi.fn();
    renderWithAdminI18n(<PaymentDetailView {...props({ invoice: { kind: "issue", onIssue } })} />);

    await user.click(screen.getByRole("button", { name: "Emitir factura" }));

    expect(onIssue).toHaveBeenCalled();
    expect(screen.queryByRole("button", { name: /^Ver la factura/ })).not.toBeInTheDocument();
  });

  it("AW57: offers Ver factura, naming the invoice, when the payment has one, and not Emitir factura", async () => {
    const user = userEvent.setup();
    const onView = vi.fn();
    renderWithAdminI18n(<PaymentDetailView {...props({ invoice: { kind: "view", number: "001-002-01-00000001", onView } })} />);

    await user.click(screen.getByRole("button", { name: "Ver la factura 001-002-01-00000001" }));

    expect(onView).toHaveBeenCalled();
    expect(screen.getByRole("button", { name: "Ver la factura 001-002-01-00000001" })).toHaveTextContent("Ver factura");
    expect(screen.queryByRole("button", { name: "Emitir factura" })).not.toBeInTheDocument();
  });

  it("AW57: says that there is no active range of invoices, in the page, and offers no action", () => {
    renderWithAdminI18n(<PaymentDetailView {...props({ invoice: { kind: "no-range" } })} />);

    expect(screen.getByText("No hay un rango CAI activo para facturas")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Emitir factura" })).not.toBeInTheDocument();
  });

  it("AW58: says it is checking whether the payment has an invoice, with a polite status and no action", () => {
    renderWithAdminI18n(<PaymentDetailView {...props({ invoice: { kind: "checking" } })} />);

    expect(screen.getByText("Comprobando si el pago ya tiene factura.")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Emitir factura" })).not.toBeInTheDocument();
  });

  it("AW58: tells that the lookup or the emission points failed, with a retry each, and offers no issuance", async () => {
    const user = userEvent.setup();
    const onRetry = vi.fn();
    const { unmount } = renderWithAdminI18n(<PaymentDetailView {...props({ invoice: { kind: "lookup-failed", onRetry } })} />);

    expect(screen.getByText("No se pudo comprobar si el pago tiene factura")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Reintentar" }));
    expect(onRetry).toHaveBeenCalledTimes(1);
    unmount();

    renderWithAdminI18n(<PaymentDetailView {...props({ invoice: { kind: "ranges-failed", onRetry } })} />);
    expect(screen.getByText("No se pudieron cargar los puntos de emisión")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Reintentar" }));
    expect(onRetry).toHaveBeenCalledTimes(2);
    expect(screen.queryByRole("button", { name: "Emitir factura" })).not.toBeInTheDocument();
  });

  it("AW57: shows nothing about invoices when the container gives no invoice state", () => {
    renderWithAdminI18n(<PaymentDetailView {...props()} />);

    expect(screen.queryByRole("button", { name: "Emitir factura" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /factura/i })).not.toBeInTheDocument();
    expect(screen.queryByText("Comprobando si el pago ya tiene factura.")).not.toBeInTheDocument();
  });
});
