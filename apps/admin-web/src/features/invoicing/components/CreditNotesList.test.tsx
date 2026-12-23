import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { creditNoteSummary } from "../../../shared/test-support/invoice-responses.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { CreditNotesList } from "./CreditNotesList.tsx";

// States. AW57, AW58: the credit notes of an invoice rendered with props alone. Loading does not apply: the notes arrive with the invoice, which has its own loading state. Empty: the
// invoice has no notes, and the table says so and offers the way forward. Error does not apply: it holds no request. Success: the notes in the order the server gave them, each with
// its number as a link that opens it (a plain click is a navigation, a modified click keeps its browser meaning), its date, its reason and its total.
const EMPTY = { label: "Emitir la primera nota de crédito", onAction: () => undefined };
const notes = [
  creditNoteSummary({ id: "n1", number: "001-002-03-00000001", reason: "amount_error", grandTotal: { amount: "230.00", currency: "HNL" } }),
  creditNoteSummary({ id: "n2", number: "001-002-03-00000002", reason: "later_scholarship_or_discount", grandTotal: { amount: "1500.50", currency: "HNL" } }),
];

describe("CreditNotesList", () => {
  it("AW57: lists each note with its number, reason and total with two decimals and its currency", () => {
    renderWithAdminI18n(<CreditNotesList notes={notes} hrefOf={(note) => `/n/${note.id}`} onOpen={vi.fn()} emptyAction={EMPTY} />);

    const second = within(screen.getByRole("row", { name: /001-002-03-00000002/ }));
    expect(second.getByText("Beca o descuento posterior")).toBeInTheDocument();
    expect(second.getAllByText(/1,500\.50/).length).toBeGreaterThan(0);
    expect(screen.getByRole("link", { name: "Ver la nota de crédito 001-002-03-00000001" })).toHaveAttribute("href", "/n/n1");
  });

  it("AW57: opens a note with a plain click and leaves a modified click to the browser", async () => {
    const user = userEvent.setup();
    const onOpen = vi.fn();
    renderWithAdminI18n(<CreditNotesList notes={notes} hrefOf={(note) => `/n/${note.id}`} onOpen={onOpen} emptyAction={EMPTY} />);
    const link = screen.getByRole("link", { name: "Ver la nota de crédito 001-002-03-00000002" });

    await user.click(link);
    expect(onOpen).toHaveBeenCalledWith(notes[1]);
    await user.keyboard("{Control>}");
    onOpen.mockClear();
    await user.click(link);
    await user.keyboard("{/Control}");
    expect(onOpen).not.toHaveBeenCalled();
  });

  it("AW58: says that the invoice has no notes and offers the way forward", async () => {
    const user = userEvent.setup();
    const onAction = vi.fn();
    renderWithAdminI18n(<CreditNotesList notes={[]} hrefOf={() => "/"} onOpen={vi.fn()} emptyAction={{ ...EMPTY, onAction }} />);

    expect(screen.getByText("Esta factura no tiene notas de crédito")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Emitir la primera nota de crédito" }));
    expect(onAction).toHaveBeenCalledOnce();
  });
});
