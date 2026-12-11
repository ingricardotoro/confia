import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { creditApplication, creditLine } from "../../../test/contract-responses.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { CreditHistoryView } from "./CreditHistoryView.tsx";

// States. AW57, AW58: the history of applications rendered with props alone. Loading: a skeleton and a spoken status. Error: the message with a retry.
// Empty: a student with no applications says so and offers to read again. Success: one row per application with its date, its amount and the charges that
// received it, each with the figure of the server, and a pagination that waits while another page is read.
const noop = () => undefined;
const TWO_LINES = creditApplication({
  amount: { amount: "500.00", currency: "HNL" },
  lines: [creditLine(), creditLine({ chargeId: "00000000-0000-4000-8000-0000000d0002", conceptName: "Matrícula", periodLabel: "2027-03", amount: { amount: "200.00", currency: "HNL" } })],
});

describe("CreditHistoryView", () => {
  it("AW57: lists each application with its amount and the charges that received it, and pages through the server", async () => {
    const user = userEvent.setup();
    const onPageChange = vi.fn();
    renderWithAdminI18n(<CreditHistoryView state={{ kind: "ready", page: { items: [TWO_LINES], page: 0, size: 1, total: 2 }, busy: false }} onPageChange={onPageChange} onRefresh={noop} />);

    const row = within(screen.getByRole("row", { name: /500\.00/ }));
    expect(row.getByText("Mensualidad, 2027-02")).toBeInTheDocument();
    expect(row.getByText("Matrícula, 2027-03")).toBeInTheDocument();
    expect(row.getAllByText(/200\.00/).length).toBeGreaterThan(0);
    await user.click(screen.getByRole("button", { name: /Siguiente/ }));
    expect(onPageChange).toHaveBeenCalledWith(1);
  });

  it("AW57: blocks the pagination while another page is being read", () => {
    renderWithAdminI18n(<CreditHistoryView state={{ kind: "ready", page: { items: [TWO_LINES], page: 0, size: 1, total: 2 }, busy: true }} onPageChange={noop} onRefresh={noop} />);

    expect(screen.getByRole("button", { name: /Siguiente/ })).toBeDisabled();
  });

  it("AW58: shows a skeleton while loading, with a spoken status", () => {
    renderWithAdminI18n(<CreditHistoryView state={{ kind: "loading" }} onPageChange={noop} onRefresh={noop} />);

    expect(screen.getByText("Cargando el historial de aplicaciones")).toBeInTheDocument();
  });

  it("AW58: shows the error with a retry", async () => {
    const user = userEvent.setup();
    const onRetry = vi.fn();
    renderWithAdminI18n(<CreditHistoryView state={{ kind: "error", title: "No se pudo cargar el historial de aplicaciones", description: "Código de seguimiento: 01J8", onRetry }} onPageChange={noop} onRefresh={noop} />);

    expect(screen.getByText(/Código de seguimiento: 01J8/)).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: /Reintentar/ }));
    expect(onRetry).toHaveBeenCalled();
  });

  it("AW58: says that nothing has been applied and offers to read again", async () => {
    const user = userEvent.setup();
    const onRefresh = vi.fn();
    renderWithAdminI18n(<CreditHistoryView state={{ kind: "empty" }} onPageChange={noop} onRefresh={onRefresh} />);

    expect(screen.getByText("Todavía no se ha aplicado saldo a favor")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Volver a consultar" }));
    expect(onRefresh).toHaveBeenCalled();
  });
});
