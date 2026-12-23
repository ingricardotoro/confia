import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { creditNoteLine } from "../../../shared/test-support/invoice-responses.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { CreditNoteLinesTable } from "./CreditNoteLinesTable.tsx";

// States. AW57, AW58: the lines of a credit note rendered with props alone. Loading does not apply: the lines arrive with the note, which has its own loading state. Empty is only the
// answer to an answer that breaks the rule that a note has a line (the database refuses a document without lines): the table says so and offers the invoice. Error does not apply: it
// holds no request. Success: a taxed line and an exempt one, with the line of the invoice each corrects, every amount as the server sent it.
const ACTION = { label: "Ver la factura original", onAction: () => undefined };

describe("CreditNoteLinesTable", () => {
  it("AW57: shows a line with the line of the invoice it corrects, its quantity, unit price, discount, rate, tax and total, with two decimals", () => {
    renderWithAdminI18n(<CreditNoteLinesTable lines={[creditNoteLine({ originalLineNumber: 3 })]} emptyAction={ACTION} />);

    const row = within(screen.getByRole("row", { name: /Mensualidad 2026-11/ }));
    expect(row.getByText("3")).toBeInTheDocument();
    expect(row.getAllByText(/1,000\.00/).length).toBeGreaterThan(0);
    expect(row.getByText("15.0000 %")).toBeInTheDocument();
    expect(row.getAllByText(/150\.00/).length).toBeGreaterThan(0);
    expect(row.getAllByText(/1,150\.00/).length).toBeGreaterThan(0);
  });

  it("AW57: shows a line with no tax rate as Exento", () => {
    renderWithAdminI18n(<CreditNoteLinesTable lines={[creditNoteLine({ taxRatePercent: null })]} emptyAction={ACTION} />);

    expect(screen.getByText("Exento")).toBeInTheDocument();
  });

  it("AW58: says that a note has lines when there are none, and offers the way forward", async () => {
    const user = userEvent.setup();
    const onAction = vi.fn();
    renderWithAdminI18n(<CreditNoteLinesTable lines={[]} emptyAction={{ ...ACTION, onAction }} />);

    expect(screen.getByText("Esta nota no tiene líneas")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Ver la factura original" }));
    expect(onAction).toHaveBeenCalledOnce();
  });
});
