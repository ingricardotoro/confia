import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { manualChargeRequest } from "../../../test/contract-responses.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { ManualChargeDetailView, type ManualChargeDetailViewProps } from "./ManualChargeDetailView.tsx";

// States. AW57, AW58: the detail of a manual charge request rendered with props alone. Loading: the skeleton with its status text. Error: the error
// state with its retry. Blocked: a 404 or a 403 told in words. Success: a pending request (with the decision actions it is given, or the note that the
// requester cannot decide), an approved one and a rejected one with their decision, and an expired one.
const DECISION = { kind: "APPROVED", decidedAt: "2026-11-02T15:00:00Z", decidedBy: "00000000-0000-4000-8000-0000000000a2", chargeId: "00000000-0000-4000-8000-0000000c0001" } as const;

function props(override: Partial<ManualChargeDetailViewProps> = {}): ManualChargeDetailViewProps {
  return {
    state: { kind: "ready", request: manualChargeRequest(), requester: "00000000-0000-4000-8000-0000000000a1", isRequester: false },
    backHref: "/charges/manual-charges",
    onBack: vi.fn(),
    onViewStudentCharges: vi.fn(),
    ...override,
  };
}

describe("ManualChargeDetailView", () => {
  it("AW57: a pending request shows the requester, the reason, the due date and the amounts the server computed, and offers the actions it is given", async () => {
    const user = userEvent.setup();
    const onApprove = vi.fn();
    const onReject = vi.fn();
    renderWithAdminI18n(<ManualChargeDetailView {...props({ onApprove, onReject })} />);

    expect(screen.getByRole("heading", { level: 2, name: "Solicitud de Reposición de carné" })).toBeInTheDocument();
    expect(screen.getAllByText("Pendiente de aprobación").length).toBeGreaterThan(0);
    expect(screen.getByText(/todavía no cambia la cuenta del estudiante/)).toBeInTheDocument();
    expect(screen.getByText("El estudiante perdió su carné y necesita uno nuevo")).toBeInTheDocument();
    expect(screen.getByText("00000000-0000-4000-8000-0000000000a1")).toBeInTheDocument();
    expect(screen.getByText("500.00 lempiras hondureños")).toBeInTheDocument();
    expect(screen.getByText("75.00 lempiras hondureños")).toBeInTheDocument();
    expect(screen.getByText("575.00 lempiras hondureños")).toBeInTheDocument();
    expect(screen.getByText("15.00")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Aprobar" }));
    await user.click(screen.getByRole("button", { name: "Rechazar" }));

    expect(onApprove).toHaveBeenCalled();
    expect(onReject).toHaveBeenCalled();
  });

  it("AW57: draws no decision when none is given, and says that another person must decide when the viewer is the requester", () => {
    renderWithAdminI18n(
      <ManualChargeDetailView {...props({ state: { kind: "ready", request: manualChargeRequest(), requester: "Usted", isRequester: true } })} />,
    );

    expect(screen.queryByRole("button", { name: "Aprobar" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Rechazar" })).not.toBeInTheDocument();
    expect(screen.getByText(/Usted hizo esta solicitud, así que otra persona con permiso de aprobación debe decidirla/)).toBeInTheDocument();
  });

  it("AW57: an approved request shows its decision and leads to the charges of the student", async () => {
    const user = userEvent.setup();
    const onViewStudentCharges = vi.fn();
    const request = manualChargeRequest({ status: "APPROVED", decision: DECISION });
    renderWithAdminI18n(<ManualChargeDetailView {...props({ onViewStudentCharges, state: { kind: "ready", request, requester: "x", isRequester: false } })} />);

    const decision = screen.getByRole("heading", { level: 3, name: "Decisión" }).nextElementSibling as HTMLElement;
    expect(within(decision).getByText("Aprobada")).toBeInTheDocument();
    expect(screen.getByText(/el cargo ya está en la cuenta del estudiante/)).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Ver cargos del estudiante" }));
    expect(onViewStudentCharges).toHaveBeenCalledWith(request.studentId);
  });

  it("AW57: a rejected request shows the reason of the rejection, and an expired one says it can no longer be approved", () => {
    const rejected = manualChargeRequest({ status: "REJECTED", decision: { ...DECISION, kind: "REJECTED", chargeId: null, reason: "No corresponde cobrar este carné" } });
    const { rerender } = renderWithAdminI18n(<ManualChargeDetailView {...props({ state: { kind: "ready", request: rejected, requester: "x", isRequester: false } })} />);
    expect(screen.getByText("No corresponde cobrar este carné")).toBeInTheDocument();

    rerender(<ManualChargeDetailView {...props({ state: { kind: "ready", request: manualChargeRequest({ status: "EXPIRED" }), requester: "x", isRequester: false } })} />);
    expect(screen.getByText(/venció sin decisión y ya no se puede aprobar/)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Aprobar" })).not.toBeInTheDocument();
  });

  it("AW57, AW58: shows the skeleton while loading, the error with its retry, and a blocked answer in words", async () => {
    const user = userEvent.setup();
    const onRetry = vi.fn();
    const { rerender } = renderWithAdminI18n(<ManualChargeDetailView {...props({ state: { kind: "loading" } })} />);
    expect(screen.getByText("Cargando la solicitud.")).toBeInTheDocument();

    rerender(<ManualChargeDetailView {...props({ state: { kind: "error", title: "No se pudo cargar la solicitud", description: "Intente de nuevo.", onRetry } })} />);
    await user.click(screen.getByRole("button", { name: "Reintentar" }));
    expect(onRetry).toHaveBeenCalled();

    rerender(<ManualChargeDetailView {...props({ state: { kind: "blocked", title: "No encontramos esta solicitud", description: "No existe." } })} />);
    expect(screen.getByText("No encontramos esta solicitud")).toBeInTheDocument();
  });

  it("AW57: tells the result of the last action", () => {
    renderWithAdminI18n(<ManualChargeDetailView {...props({ notice: { tone: "success", message: "Se aprobó la solicitud." } })} />);

    expect(screen.getByText("Se aprobó la solicitud.")).toBeInTheDocument();
  });
});
