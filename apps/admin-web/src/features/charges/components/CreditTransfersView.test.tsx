import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { creditLine, creditTransfer } from "../../../test/contract-responses.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { CreditTransfersView, type CreditTransfersState, type CreditTransfersViewProps } from "./CreditTransfersView.tsx";

// States. AW57, AW58: the transfers of credit of a student rendered with props alone. Loading: a skeleton and a spoken status. Error: the message with a retry.
// Empty: a student with no transfers says so and offers to read again. Success: one row per request with its pair, its amount and its state, the actions only
// where the container says the person may decide, the charges an approval paid, the reason of a rejection, and a pagination that waits while another page is read.
const noop = () => undefined;
const props = (override: Partial<CreditTransfersViewProps> = {}): CreditTransfersViewProps => ({
  state: { kind: "ready", page: { items: [creditTransfer()], page: 0, size: 10, total: 1 }, busy: false },
  canDecide: () => true,
  onPageChange: noop,
  onApprove: noop,
  onReject: noop,
  onRefresh: noop,
  ...override,
});

describe("CreditTransfersView", () => {
  it("AW57: lists each request with who gives, who receives, the amount the server sent and its state, and when a pending one expires", () => {
    renderWithAdminI18n(<CreditTransfersView {...props()} />);

    const row = within(screen.getByRole("row", { name: /300\.00/ }));
    expect(row.getByText("De E-000001 a E-000002")).toBeInTheDocument();
    expect(row.getByText("Pendiente de aprobación")).toBeInTheDocument();
    expect(row.getByText(/Vence el/)).toBeInTheDocument();
    expect(row.getByText("El hermano tiene una deuda abierta y la familia lo pidió.")).toBeInTheDocument();
  });

  it("AW57: offers Approve and Reject where the container says so, with the pair in their names, and reports the request", async () => {
    const user = userEvent.setup();
    const onApprove = vi.fn();
    const onReject = vi.fn();
    const request = creditTransfer();
    renderWithAdminI18n(<CreditTransfersView {...props({ state: { kind: "ready", page: { items: [request], page: 0, size: 10, total: 1 }, busy: false }, onApprove, onReject })} />);

    await user.click(screen.getByRole("button", { name: "Aprobar la transferencia de E-000001 a E-000002" }));
    await user.click(screen.getByRole("button", { name: "Rechazar la transferencia de E-000001 a E-000002" }));

    expect(onApprove).toHaveBeenCalledWith(request);
    expect(onReject).toHaveBeenCalledWith(request);
  });

  it("AW57: draws no action where the person may not decide", () => {
    renderWithAdminI18n(<CreditTransfersView {...props({ canDecide: () => false })} />);

    expect(screen.queryByRole("button", { name: /Aprobar/ })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Rechazar/ })).not.toBeInTheDocument();
  });

  it("AW57: lists the charges an approved request paid and the reason of a rejected one", () => {
    const approved = creditTransfer({
      id: "00000000-0000-4000-8000-000000a00002",
      status: "APPROVED",
      lines: [creditLine({ amount: { amount: "300.00", currency: "HNL" } })],
      decision: { kind: "APPROVED", decidedAt: "2026-11-02T12:00:00Z", decidedBy: "00000000-0000-4000-8000-0000000000a1" },
    });
    const rejected = creditTransfer({
      id: "00000000-0000-4000-8000-000000a00003",
      status: "REJECTED",
      decision: { kind: "REJECTED", decidedAt: "2026-11-02T12:00:00Z", decidedBy: "00000000-0000-4000-8000-0000000000a1", reason: "La familia ya pagó esa deuda por otro medio." },
    });
    renderWithAdminI18n(<CreditTransfersView {...props({ state: { kind: "ready", page: { items: [approved, rejected], page: 0, size: 10, total: 2 }, busy: false }, canDecide: () => false })} />);

    expect(screen.getByText("Mensualidad, 2027-02")).toBeInTheDocument();
    expect(screen.getByText("Aprobada")).toBeInTheDocument();
    expect(screen.getByText("Motivo del rechazo: La familia ya pagó esa deuda por otro medio.")).toBeInTheDocument();
  });

  it("AW57: pages through the server and blocks the pagination while another page is being read", async () => {
    const user = userEvent.setup();
    const onPageChange = vi.fn();
    const state: CreditTransfersState = { kind: "ready", page: { items: [creditTransfer()], page: 0, size: 1, total: 2 }, busy: false };
    const { rerender } = renderWithAdminI18n(<CreditTransfersView {...props({ state, onPageChange })} />);

    await user.click(screen.getByRole("button", { name: /Siguiente/ }));
    expect(onPageChange).toHaveBeenCalledWith(1);

    rerender(<CreditTransfersView {...props({ state: { kind: "ready", page: { items: [creditTransfer()], page: 0, size: 1, total: 2 }, busy: true } })} />);
    expect(screen.getByRole("button", { name: /Siguiente/ })).toBeDisabled();
  });

  it("AW57: tells the success of a request or a decision in a live region", () => {
    renderWithAdminI18n(<CreditTransfersView {...props({ notice: "La transferencia quedó aprobada." })} />);

    const live = screen.getAllByRole("status").find((node) => node.getAttribute("aria-live") === "polite");
    expect(live).toHaveTextContent("La transferencia quedó aprobada.");
  });

  it("AW58: shows a skeleton while loading, with a spoken status", () => {
    renderWithAdminI18n(<CreditTransfersView {...props({ state: { kind: "loading" } })} />);

    expect(screen.getByText("Cargando las transferencias")).toBeInTheDocument();
  });

  it("AW58: shows the error with a retry", async () => {
    const user = userEvent.setup();
    const onRetry = vi.fn();
    renderWithAdminI18n(<CreditTransfersView {...props({ state: { kind: "error", title: "No se pudieron cargar las transferencias", description: "Código de seguimiento: 01J8", onRetry } })} />);

    expect(screen.getByText(/Código de seguimiento: 01J8/)).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: /Reintentar/ }));
    expect(onRetry).toHaveBeenCalled();
  });

  it("AW58: says that there are no transfers and offers to read again", async () => {
    const user = userEvent.setup();
    const onRefresh = vi.fn();
    renderWithAdminI18n(<CreditTransfersView {...props({ state: { kind: "empty" }, onRefresh })} />);

    expect(screen.getByText("Todavía no hay transferencias")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Volver a consultar" }));
    expect(onRefresh).toHaveBeenCalled();
  });
});
