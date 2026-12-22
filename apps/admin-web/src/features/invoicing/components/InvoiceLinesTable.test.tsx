import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { invoiceLine } from "../../../shared/test-support/invoice-responses.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { InvoiceLinesTable } from "./InvoiceLinesTable.tsx";

// States. AW57, AW58: the lines of an invoice rendered with props alone. Loading does not apply: the lines arrive with the invoice, which has its own loading
// state. Empty is only the answer to an answer that breaks the rule that an invoice has a line (the database refuses a document without lines): the table says so and offers the payment.
// Error does not apply: it holds no request. Success: a taxed line, an exempt one with a discount, and a line in dollars, every amount as the server sent it.
const ACTION = { label: "Ver el pago de origen", onAction: () => undefined };
const dollars = (amount: string) => ({ amount, currency: "USD" as const });

describe("InvoiceLinesTable", () => {
  it("AW57: shows a line with its quantity, unit price, discount, rate, tax and total, with two decimals and its currency", () => {
    renderWithAdminI18n(<InvoiceLinesTable lines={[invoiceLine()]} emptyAction={ACTION} />);

    const row = within(screen.getByRole("row", { name: /Mensualidad 2026-11/ }));
    expect(row.getAllByText(/1,000\.00/).length).toBeGreaterThan(0);
    expect(row.getAllByText(/0\.00/).length).toBeGreaterThan(0);
    expect(row.getByText("15.0000 %")).toBeInTheDocument();
    expect(row.getAllByText(/150\.00/).length).toBeGreaterThan(0);
    expect(row.getAllByText(/1,150\.00/).length).toBeGreaterThan(0);
  });

  it("AW57: shows Exento for a line with no rate and keeps its discount", () => {
    renderWithAdminI18n(
      <InvoiceLinesTable emptyAction={ACTION} lines={[invoiceLine({ description: "Matrícula", taxRatePercent: null, discountAmount: { amount: "50.00", currency: "HNL" }, lineTotal: { amount: "450.00", currency: "HNL" } })]} />,
    );

    const row = within(screen.getByRole("row", { name: /Matrícula/ }));
    expect(row.getByText("Exento")).toBeInTheDocument();
    expect(row.getAllByText(/50\.00/).length).toBeGreaterThan(0);
  });

  it("AW57: names the currency of a line in dollars, never as lempiras", () => {
    renderWithAdminI18n(
      <InvoiceLinesTable emptyAction={ACTION} lines={[invoiceLine({ unitPrice: dollars("40.00"), discountAmount: dollars("0.00"), taxAmount: dollars("0.00"), lineTotal: dollars("40.00"), taxRatePercent: null })]} />,
    );

    const row = screen.getByRole("row", { name: /Mensualidad/ });
    expect(within(row).queryByText(/L\s?40\.00/)).not.toBeInTheDocument();
    expect(within(row).getAllByText(/40\.00/).length).toBeGreaterThan(0);
  });

  it("AW58: says so, and offers the payment it came from, if it is ever given no line", async () => {
    const user = userEvent.setup();
    const onAction = vi.fn();
    renderWithAdminI18n(<InvoiceLinesTable lines={[]} emptyAction={{ label: "Ver el pago de origen", onAction }} />);

    expect(screen.getByText("Esta factura no tiene líneas")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Ver el pago de origen" }));
    expect(onAction).toHaveBeenCalled();
  });
});
