import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { adjustmentRequest } from "../../../test/contract-responses.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { AdjustmentDetailView, type AdjustmentDetailViewProps } from "./AdjustmentDetailView.tsx";

// States. AW57, AW58: the detail of an adjustment request rendered with props alone. Loading: the skeleton with its status text. Error: the error
// state with its retry. Blocked: a 404 or a 403 told in words. Success: a pending request (with the decision actions it is given, or the note that the
// requester cannot decide), an approved one and a rejected one with their decision, and an expired one.
const DECISION = { kind: "APPROVED", decidedAt: "2026-11-02T15:00:00Z", decidedBy: "00000000-0000-4000-8000-0000000000a2", ledgerTransactionId: "00000000-0000-4000-8000-0000000c0001" } as const;

function props(override: Partial<AdjustmentDetailViewProps> = {}): AdjustmentDetailViewProps {
  return {
    state: { kind: "ready", request: adjustmentRequest(), requester: "00000000-0000-4000-8000-0000000000a1", isRequester: false },
    backHref: "/charges/adjustments",
    onBack: vi.fn(),
    onViewStudentCharges: vi.fn(),
    ...override,
  };
}

describe("AdjustmentDetailView", () => {
  it("AW57: a pending request shows the requester, the reason and the amount as the server holds it, and offers the actions it is given", async () => {
    const user = userEvent.setup();
    const onApprove = vi.fn();
    const onReject = vi.fn();
    renderWithAdminI18n(<AdjustmentDetailView {...props({ onApprove, onReject })} />);

    expect(screen.getByRole("heading", { level: 2, name: "Solicitud de ajuste de Mensualidad" })).toBeInTheDocument();
    expect(screen.getAllByText("Pendiente de aprobación").length).toBeGreaterThan(0);
    expect(screen.getByText(/todavía no cambia lo que se debe del cargo/)).toBeInTheDocument();
    expect(screen.getByText("Se cobró de más por un error de captura en la caja")).toBeInTheDocument();
    expect(screen.getByText("00000000-0000-4000-8000-0000000000a1")).toBeInTheDocument();
    expect(screen.getByText("100.00 lempiras hondureños")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Aprobar" }));
    await user.click(screen.getByRole("button", { name: "Rechazar" }));

    expect(onApprove).toHaveBeenCalled();
    expect(onReject).toHaveBeenCalled();
  });

  it("AW57: names a charge with no concept in the heading without it", () => {
    renderWithAdminI18n(
      <AdjustmentDetailView {...props({ state: { kind: "ready", request: adjustmentRequest({ conceptName: null, conceptCode: null }), requester: "x", isRequester: false } })} />,
    );

    expect(screen.getByRole("heading", { level: 2, name: "Solicitud de ajuste" })).toBeInTheDocument();
  });

  it("AW57: draws no decision when none is given, and says that another person must decide when the viewer is the requester", () => {
    renderWithAdminI18n(<AdjustmentDetailView {...props({ state: { kind: "ready", request: adjustmentRequest(), requester: "Usted", isRequester: true } })} />);

    expect(screen.queryByRole("button", { name: "Aprobar" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Rechazar" })).not.toBeInTheDocument();
    expect(screen.getByText(/Usted hizo esta solicitud, así que otra persona con permiso de aprobación debe decidirla/)).toBeInTheDocument();
  });

  it("AW57: an approved request shows its decision and leads to the charges of the student", async () => {
    const user = userEvent.setup();
    const onViewStudentCharges = vi.fn();
    const request = adjustmentRequest({ status: "APPROVED", decision: DECISION });
    renderWithAdminI18n(<AdjustmentDetailView {...props({ onViewStudentCharges, state: { kind: "ready", request, requester: "x", isRequester: false } })} />);

    const decision = screen.getByRole("heading", { level: 3, name: "Decisión" }).nextElementSibling as HTMLElement;
    expect(within(decision).getByText("Aprobada")).toBeInTheDocument();
    expect(screen.getByText(/lo que se debe del cargo bajó por el monto del ajuste/)).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Ver cargos del estudiante" }));
    expect(onViewStudentCharges).toHaveBeenCalledWith(request.studentId);
  });

  it("AW57: a rejected request shows the reason of the rejection, and an expired one says it can no longer be approved", () => {
    const rejected = adjustmentRequest({ status: "REJECTED", decision: { ...DECISION, kind: "REJECTED", ledgerTransactionId: null, reason: "El cobro estaba bien y no corresponde ajustarlo" } });
    const { rerender } = renderWithAdminI18n(<AdjustmentDetailView {...props({ state: { kind: "ready", request: rejected, requester: "x", isRequester: false } })} />);
    expect(screen.getByText("El cobro estaba bien y no corresponde ajustarlo")).toBeInTheDocument();
    expect(screen.getByText(/no cambió lo que se debe del cargo/)).toBeInTheDocument();

    rerender(<AdjustmentDetailView {...props({ state: { kind: "ready", request: adjustmentRequest({ status: "EXPIRED" }), requester: "x", isRequester: false } })} />);
    expect(screen.getByText(/venció sin decisión y ya no se puede aprobar/)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Aprobar" })).not.toBeInTheDocument();
  });

  it("AW57, AW58: shows the skeleton while loading, the error with its retry, and a blocked answer in words", async () => {
    const user = userEvent.setup();
    const onRetry = vi.fn();
    const { rerender } = renderWithAdminI18n(<AdjustmentDetailView {...props({ state: { kind: "loading" } })} />);
    expect(screen.getByText("Cargando la solicitud.")).toBeInTheDocument();

    rerender(<AdjustmentDetailView {...props({ state: { kind: "error", title: "No se pudo cargar la solicitud", description: "Intente de nuevo.", onRetry } })} />);
    await user.click(screen.getByRole("button", { name: "Reintentar" }));
    expect(onRetry).toHaveBeenCalled();

    rerender(<AdjustmentDetailView {...props({ state: { kind: "blocked", title: "No encontramos esta solicitud", description: "No existe." } })} />);
    expect(screen.getByText("No encontramos esta solicitud")).toBeInTheDocument();
  });

  it("AW57: tells the result of the last action", () => {
    renderWithAdminI18n(<AdjustmentDetailView {...props({ notice: { tone: "success", message: "Se aprobó el ajuste." } })} />);

    expect(screen.getByText("Se aprobó el ajuste.")).toBeInTheDocument();
  });
});
