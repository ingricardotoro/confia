import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { creditRefund } from "../../../test/contract-responses.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { CreditRefundsView, type CreditRefundsViewProps } from "./CreditRefundsView.tsx";

// States. AW57, AW58: the refunds of a student rendered with props alone. Loading: a skeleton and a spoken status. Error: the message with a retry. Empty: a
// student with no refunds says so and offers to read again. Success: one row per request with its method, its amount and its state, each action only where the
// container says the person may use it, what became of a refund, and a pagination that waits while another page is read.
const noop = () => undefined;
const props = (override: Partial<CreditRefundsViewProps> = {}): CreditRefundsViewProps => ({
  state: { kind: "ready", page: { items: [creditRefund()], page: 0, size: 10, total: 1 }, busy: false },
  canDecide: () => true,
  canCancel: () => true,
  canDeliver: () => true,
  onPageChange: noop,
  onApprove: noop,
  onReject: noop,
  onCancel: noop,
  onDeliver: noop,
  onRefresh: noop,
  ...override,
});

describe("CreditRefundsView", () => {
  it("AW57: lists each request with its student, method, the amount the server sent and its state, and when a pending one expires", () => {
    renderWithAdminI18n(<CreditRefundsView {...props()} />);

    const row = within(screen.getByRole("row", { name: /300\.00/ }));
    expect(row.getByText("E-000001")).toBeInTheDocument();
    expect(row.getByText("Efectivo")).toBeInTheDocument();
    expect(row.getByText("Pendiente de aprobación")).toBeInTheDocument();
    expect(row.getByText(/Vence el/)).toBeInTheDocument();
    expect(row.getByText("La familia pidió que se devuelva el saldo a favor.")).toBeInTheDocument();
  });

  it("AW57: offers each action where the container says so, with the student and the day in its name, and reports the request", async () => {
    const user = userEvent.setup();
    const [onApprove, onReject, onCancel, onDeliver] = [vi.fn(), vi.fn(), vi.fn(), vi.fn()];
    const refund = creditRefund();
    renderWithAdminI18n(<CreditRefundsView {...props({ onApprove, onReject, onCancel, onDeliver })} />);

    await user.click(screen.getByRole("button", { name: /^Aprobar el reembolso de E-000001 solicitado el/ }));
    await user.click(screen.getByRole("button", { name: /^Rechazar el reembolso de E-000001 solicitado el/ }));
    await user.click(screen.getByRole("button", { name: /^Cancelar el reembolso de E-000001 solicitado el/ }));
    await user.click(screen.getByRole("button", { name: /^Marcar entregado el reembolso de E-000001 solicitado el/ }));

    for (const handler of [onApprove, onReject, onCancel, onDeliver]) expect(handler).toHaveBeenCalledWith(refund);
  });

  it("AW57: draws no action where the person may not use it", () => {
    renderWithAdminI18n(<CreditRefundsView {...props({ canDecide: () => false, canCancel: () => false, canDeliver: () => false })} />);

    expect(screen.queryByRole("button", { name: /Aprobar|Rechazar|Cancelar|Marcar entregado/ })).not.toBeInTheDocument();
  });

  it("AW57: tells the reason of a rejection and of a cancellation, and the day and the transfer of a delivery", () => {
    const items = [
      creditRefund({ id: "00000000-0000-4000-8000-000000b00002", status: "REJECTED", decision: { kind: "REJECTED", decidedAt: "2026-11-02T12:00:00Z", decidedBy: "00000000-0000-4000-8000-0000000000a1", reason: "El saldo ya se usó en otra gestión." } }),
      creditRefund({ id: "00000000-0000-4000-8000-000000b00003", status: "CANCELLED", cancellation: { cancelledAt: "2026-11-02T12:00:00Z", cancelledBy: "00000000-0000-4000-8000-0000000000a1", reason: "La familia ya no lo necesita." } }),
      creditRefund({
        id: "00000000-0000-4000-8000-000000b00004",
        status: "DELIVERED",
        method: "BANK_TRANSFER",
        delivery: { deliveredAt: "2026-11-03T12:00:00Z", deliveredBy: "00000000-0000-4000-8000-0000000000a1", ledgerTransactionId: "00000000-0000-4000-8000-000000c00001", bankName: "Atlántida", bankReference: "TRF-001234" },
      }),
    ];
    renderWithAdminI18n(<CreditRefundsView {...props({ state: { kind: "ready", page: { items, page: 0, size: 10, total: 3 }, busy: false } })} />);

    expect(screen.getByText("Motivo del rechazo: El saldo ya se usó en otra gestión.")).toBeInTheDocument();
    expect(screen.getByText("Motivo de la cancelación: La familia ya no lo necesita.")).toBeInTheDocument();
    expect(screen.getByText(/Entregado el/)).toBeInTheDocument();
    expect(screen.getByText("Banco Atlántida, referencia TRF-001234")).toBeInTheDocument();
  });

  it("AW58: shows a skeleton with a spoken status while loading", () => {
    renderWithAdminI18n(<CreditRefundsView {...props({ state: { kind: "loading" } })} />);

    expect(screen.getByText("Cargando los reembolsos")).toBeInTheDocument();
    expect(screen.queryByRole("table")).not.toBeInTheDocument();
  });

  it("AW58: tells a failed read with a retry", async () => {
    const user = userEvent.setup();
    const onRetry = vi.fn();
    renderWithAdminI18n(<CreditRefundsView {...props({ state: { kind: "error", title: "No se pudieron cargar los reembolsos", description: "Intente de nuevo.", onRetry } })} />);

    expect(screen.getByText("No se pudieron cargar los reembolsos")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: /Reintentar/ }));
    expect(onRetry).toHaveBeenCalled();
  });

  it("AW58: says in words that there are no refunds and offers to read again", async () => {
    const user = userEvent.setup();
    const onRefresh = vi.fn();
    renderWithAdminI18n(<CreditRefundsView {...props({ state: { kind: "empty" }, onRefresh })} />);

    expect(screen.getByText("Todavía no hay reembolsos")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Volver a consultar" }));
    expect(onRefresh).toHaveBeenCalled();
  });

  it("AW57: tells the success of the last write in a live region, and pages in the server", async () => {
    const user = userEvent.setup();
    const onPageChange = vi.fn();
    renderWithAdminI18n(
      <CreditRefundsView {...props({ notice: "El reembolso quedó aprobado.", onPageChange, state: { kind: "ready", page: { items: [creditRefund()], page: 0, size: 10, total: 25 }, busy: false } })} />,
    );

    const live = screen.getAllByRole("status").find((node) => node.getAttribute("aria-live") === "polite");
    expect(live).toHaveTextContent("El reembolso quedó aprobado.");
    await user.click(within(screen.getByRole("navigation", { name: "Páginas de los reembolsos" })).getByRole("button", { name: /Siguiente/ }));
    expect(onPageChange).toHaveBeenCalledWith(1);
  });
});
