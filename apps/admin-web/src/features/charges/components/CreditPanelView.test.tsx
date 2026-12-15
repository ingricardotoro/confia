import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { currencyCredit, creditLine } from "../../../test/contract-responses.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { CreditPanelView } from "./CreditPanelView.tsx";

// States. AW57, AW58: the credit panel of the statement rendered with props alone. Loading: a skeleton and a spoken status. Error: the message with a
// retry. Empty: a student with no credit says so and offers to read again. Success: the figures the server sent, the action only for who may apply, a note
// when there is no open charge, and the notice of an application in a live region.
const noop = () => undefined;

describe("CreditPanelView", () => {
  it("AW57: shows the three figures of the credit as the server sent them and offers the action to a person who may apply", async () => {
    const user = userEvent.setup();
    const onApply = vi.fn();
    renderWithAdminI18n(<CreditPanelView state={{ kind: "ready", credits: [currencyCredit()] }} canApply onApply={onApply} onRefresh={noop} />);

    const card = within(screen.getByRole("heading", { name: /Saldo a favor en/ }).closest("section") ?? document.body);
    expect(card.getByText("Saldo a favor disponible")).toBeInTheDocument();
    expect(card.getAllByText(/500\.00/).length).toBeGreaterThan(0);
    expect(card.getAllByText(/300\.00/).length).toBeGreaterThan(0);
    expect(card.getAllByText(/200\.00/).length).toBeGreaterThan(0);
    await user.click(screen.getByRole("button", { name: /Aplicar saldo a favor en/ }));
    expect(onApply).toHaveBeenCalledWith("HNL");
  });

  it("AW57: draws no action without the permission to apply, and no action when no charge is open", () => {
    const { rerender } = renderWithAdminI18n(<CreditPanelView state={{ kind: "ready", credits: [currencyCredit()] }} canApply={false} onApply={noop} onRefresh={noop} />);
    expect(screen.queryByRole("button", { name: /Aplicar saldo a favor/ })).not.toBeInTheDocument();

    rerender(<CreditPanelView state={{ kind: "ready", credits: [currencyCredit({ preview: [] })] }} canApply onApply={noop} onRefresh={noop} />);
    expect(screen.queryByRole("button", { name: /Aplicar saldo a favor/ })).not.toBeInTheDocument();
    expect(screen.getByText(/no tiene cargos abiertos en esta moneda/)).toBeInTheDocument();
  });

  it("AW57: offers the transfer to a sibling only for a currency the container says may be transferred, next to the application, and reports the currency", async () => {
    const user = userEvent.setup();
    const onTransfer = vi.fn();
    const { rerender } = renderWithAdminI18n(
      <CreditPanelView state={{ kind: "ready", credits: [currencyCredit()] }} canApply onApply={noop} canTransfer={(currency) => currency === "HNL"} onTransfer={onTransfer} onRefresh={noop} />,
    );

    expect(screen.getByRole("button", { name: /Aplicar saldo a favor en/ })).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: /Transferir a un hermano el saldo a favor en/ }));
    expect(onTransfer).toHaveBeenCalledWith("HNL");

    rerender(<CreditPanelView state={{ kind: "ready", credits: [currencyCredit()] }} canApply onApply={noop} canTransfer={() => false} onTransfer={onTransfer} onRefresh={noop} />);
    expect(screen.queryByRole("button", { name: /Transferir a un hermano/ })).not.toBeInTheDocument();
  });

  it("AW57: offers the transfer even when no charge of the student is open, because it pays the charges of the sibling", () => {
    renderWithAdminI18n(<CreditPanelView state={{ kind: "ready", credits: [currencyCredit({ preview: [] })] }} canApply onApply={noop} canTransfer={() => true} onTransfer={noop} onRefresh={noop} />);

    expect(screen.getByText(/no tiene cargos abiertos en esta moneda/)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Aplicar saldo a favor/ })).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: /Transferir a un hermano/ })).toBeInTheDocument();
  });

  it("AW57: offers the refund to a guardian only for a currency the container says may be refunded, and reports the currency", async () => {
    const user = userEvent.setup();
    const onRefund = vi.fn();
    const { rerender } = renderWithAdminI18n(
      <CreditPanelView state={{ kind: "ready", credits: [currencyCredit({ preview: [] })] }} canApply={false} onApply={noop} canRefund={(currency) => currency === "HNL"} onRefund={onRefund} onRefresh={noop} />,
    );

    await user.click(screen.getByRole("button", { name: /Reembolsar el saldo a favor en/ }));
    expect(onRefund).toHaveBeenCalledWith("HNL");

    rerender(<CreditPanelView state={{ kind: "ready", credits: [currencyCredit()] }} canApply onApply={noop} canRefund={() => false} onRefund={onRefund} onRefresh={noop} />);
    expect(screen.queryByRole("button", { name: /Reembolsar/ })).not.toBeInTheDocument();
  });

  it("AW57: tells the success of an application in a live region", () => {
    renderWithAdminI18n(<CreditPanelView state={{ kind: "ready", credits: [currencyCredit({ preview: [creditLine()] })] }} canApply notice="El saldo a favor se aplicó." onApply={noop} onRefresh={noop} />);

    const live = screen.getAllByRole("status").find((node) => node.getAttribute("aria-live") === "polite");
    expect(live).toHaveTextContent("El saldo a favor se aplicó.");
  });

  it("AW58: shows a skeleton while loading, with a spoken status", () => {
    renderWithAdminI18n(<CreditPanelView state={{ kind: "loading" }} canApply onApply={noop} onRefresh={noop} />);

    expect(screen.getByText("Cargando el saldo a favor")).toBeInTheDocument();
  });

  it("AW58: shows the error with a retry that reads again", async () => {
    const user = userEvent.setup();
    const onRetry = vi.fn();
    renderWithAdminI18n(<CreditPanelView state={{ kind: "error", title: "No se pudo cargar el saldo a favor", description: "Intente de nuevo. Código de seguimiento: 01J8", onRetry }} canApply onApply={noop} onRefresh={noop} />);

    expect(screen.getByText(/Código de seguimiento: 01J8/)).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: /Reintentar/ }));
    expect(onRetry).toHaveBeenCalled();
  });

  it("AW58: says in words that the student has no credit and offers to read again", async () => {
    const user = userEvent.setup();
    const onRefresh = vi.fn();
    renderWithAdminI18n(<CreditPanelView state={{ kind: "empty" }} canApply onApply={noop} onRefresh={onRefresh} />);

    expect(screen.getByText("El estudiante no tiene saldo a favor")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Volver a consultar" }));
    expect(onRefresh).toHaveBeenCalled();
  });
});
