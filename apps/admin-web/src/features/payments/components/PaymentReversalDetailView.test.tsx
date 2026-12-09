import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { paymentReversal } from "../../../test/contract-responses.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { PaymentReversalDetailView, type PaymentReversalDetailViewProps } from "./PaymentReversalDetailView.tsx";

// States. AW57, AW58: the detail of a reversal request rendered with props alone. Loading: the skeleton with its status text. Error: the error state with its retry.
// Blocked: a 404 or a 403 told in words. Success: a pending request (with the decision actions it is given, or the note that the requester cannot decide),
// an approved one and a rejected one with their decision, and an expired one.
const DECISION = { kind: "APPROVED", decidedAt: "2026-11-02T15:00:00Z", decidedBy: "00000000-0000-4000-8000-0000000000a2", ledgerTransactionId: "00000000-0000-4000-8000-0000000c0001" } as const;

function props(override: Partial<PaymentReversalDetailViewProps> = {}): PaymentReversalDetailViewProps {
  return {
    state: { kind: "ready", request: paymentReversal(), requester: "00000000-0000-4000-8000-0000000000c9", isRequester: false },
    backHref: "/payments/reversals",
    onBack: vi.fn(),
    onViewPayment: vi.fn(),
    ...override,
  };
}

describe("PaymentReversalDetailView", () => {
  it("a pending request shows the requester, the reason and the amount as the server holds it, and offers the actions it is given", async () => {
    const user = userEvent.setup();
    const onApprove = vi.fn();
    const onReject = vi.fn();
    renderWithAdminI18n(<PaymentReversalDetailView {...props({ onApprove, onReject })} />);

    expect(screen.getByRole("heading", { level: 2, name: "Reverso del pago de EST-0001" })).toBeInTheDocument();
    expect(screen.getAllByText("Pendiente de aprobación").length).toBeGreaterThan(0);
    expect(screen.getByText(/Esta solicitud espera la decisión de otra persona/)).toBeInTheDocument();
    expect(screen.getByText("Cobro duplicado por un error de captura en la caja")).toBeInTheDocument();
    expect(screen.getByText("00000000-0000-4000-8000-0000000000c9")).toBeInTheDocument();
    expect(screen.getByText("1,500.00 lempiras hondureños")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Aprobar" }));
    await user.click(screen.getByRole("button", { name: "Rechazar" }));

    expect(onApprove).toHaveBeenCalled();
    expect(onReject).toHaveBeenCalled();
  });

  it("names a request with no student code in the heading without it", () => {
    renderWithAdminI18n(<PaymentReversalDetailView {...props({ state: { kind: "ready", request: paymentReversal({ studentCode: null }), requester: "x", isRequester: false } })} />);

    expect(screen.getByRole("heading", { level: 2, name: "Solicitud de reverso" })).toBeInTheDocument();
  });

  it("draws no decision when none is given, and says that another person must decide when the viewer is the requester", () => {
    renderWithAdminI18n(<PaymentReversalDetailView {...props({ state: { kind: "ready", request: paymentReversal(), requester: "Usted", isRequester: true } })} />);

    expect(screen.queryByRole("button", { name: "Aprobar" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Rechazar" })).not.toBeInTheDocument();
    expect(screen.getByText(/Usted hizo esta solicitud, así que otra persona debe decidirla/)).toBeInTheDocument();
  });

  it("an approved request shows its decision and leads to the payment", async () => {
    const user = userEvent.setup();
    const onViewPayment = vi.fn();
    const request = paymentReversal({ status: "APPROVED", decision: DECISION });
    renderWithAdminI18n(<PaymentReversalDetailView {...props({ onViewPayment, state: { kind: "ready", request, requester: "x", isRequester: false } })} />);

    const decision = screen.getByRole("heading", { level: 3, name: "Decisión" }).nextElementSibling as HTMLElement;
    expect(within(decision).getByText("Aprobada")).toBeInTheDocument();
    expect(screen.getByText(/el pago quedó reversado/)).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Ver el pago" }));
    expect(onViewPayment).toHaveBeenCalledWith(request.paymentId);
  });

  it("a rejected request shows the reason of the rejection, and an expired one says the payment stays confirmed", () => {
    const rejected = paymentReversal({ status: "REJECTED", decision: { ...DECISION, kind: "REJECTED", ledgerTransactionId: null, reason: "El cobro estaba bien y no corresponde reversarlo" } });
    const { rerender } = renderWithAdminI18n(<PaymentReversalDetailView {...props({ state: { kind: "ready", request: rejected, requester: "x", isRequester: false } })} />);
    expect(screen.getByText("El cobro estaba bien y no corresponde reversarlo")).toBeInTheDocument();
    expect(screen.getByText(/El pago sigue confirmado y nada cambió en el libro mayor/)).toBeInTheDocument();

    rerender(<PaymentReversalDetailView {...props({ state: { kind: "ready", request: paymentReversal({ status: "EXPIRED" }), requester: "x", isRequester: false } })} />);
    expect(screen.getByText(/venció sin que nadie la decidiera. El pago sigue confirmado/)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Aprobar" })).not.toBeInTheDocument();
  });

  it("shows the skeleton while loading, the error with its retry, and a blocked answer in words", async () => {
    const user = userEvent.setup();
    const onRetry = vi.fn();
    const { rerender } = renderWithAdminI18n(<PaymentReversalDetailView {...props({ state: { kind: "loading" } })} />);
    expect(screen.getByText("Cargando la solicitud de reverso.")).toBeInTheDocument();

    rerender(<PaymentReversalDetailView {...props({ state: { kind: "error", title: "No se pudo cargar la solicitud de reverso", description: "Intente de nuevo.", onRetry } })} />);
    await user.click(screen.getByRole("button", { name: "Reintentar" }));
    expect(onRetry).toHaveBeenCalled();

    rerender(<PaymentReversalDetailView {...props({ state: { kind: "blocked", title: "No encontramos esta solicitud", description: "No existe." } })} />);
    expect(screen.getByText("No encontramos esta solicitud")).toBeInTheDocument();
  });

  it("tells the result of the last action", () => {
    renderWithAdminI18n(<PaymentReversalDetailView {...props({ notice: { tone: "success", message: "El pago quedó reversado." } })} />);

    expect(screen.getByText("El pago quedó reversado.")).toBeInTheDocument();
  });
});
