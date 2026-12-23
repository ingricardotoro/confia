import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { creditNoteBody } from "../../../shared/test-support/invoice-responses.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { CreditNoteDetailView, type CreditNoteDetailViewProps } from "./CreditNoteDetailView.tsx";

// States. AW57, AW58: one credit note rendered with props alone. Loading: a skeleton with the shape of the page and a polite status. Error: title, description and a retry. Blocked: a note that is not
// in this institution or not the person, or a missing permission, with the way back and no retry. Empty does not apply: a note always has at least one line and its totals. Success: a note with its
// reason and words, the invoice it corrects as a link, the just-issued notice, and the fiscal format said to be provisional.
function props(override: Partial<CreditNoteDetailViewProps> = {}): CreditNoteDetailViewProps {
  return {
    state: { kind: "ready", note: creditNoteBody() },
    backHref: "/payments",
    onBack: vi.fn(),
    invoiceHrefOf: (id) => `/invoicing/invoices/${id}`,
    onViewInvoice: vi.fn(),
    onViewPayment: vi.fn(),
    ...override,
  };
}

describe("CreditNoteDetailView", () => {
  it("AW57: shows the number as the title, the status in text and the provisional note", () => {
    renderWithAdminI18n(<CreditNoteDetailView {...props()} />);

    expect(screen.getByRole("heading", { level: 2, name: "001-002-03-00000001" })).toBeInTheDocument();
    expect(screen.getAllByText("Emitida").length).toBeGreaterThan(0);
    expect(screen.getByText("Formato fiscal provisional")).toBeInTheDocument();
  });

  it("AW57: shows the words of the person only when there are some", () => {
    const { unmount } = renderWithAdminI18n(<CreditNoteDetailView {...props()} />);
    expect(screen.queryByText("Explicación")).not.toBeInTheDocument();
    unmount();

    renderWithAdminI18n(<CreditNoteDetailView {...props({ state: { kind: "ready", note: creditNoteBody({ reason: "other", reasonText: "Cobro duplicado" }) } })} />);
    expect(screen.getByText("Cobro duplicado")).toBeInTheDocument();
  });

  it("AW57: says that the receiver has an RTN without showing it", () => {
    renderWithAdminI18n(<CreditNoteDetailView {...props({ state: { kind: "ready", note: creditNoteBody({ receiverHasRtn: true }) } })} />);

    expect(screen.getByText("Registrado en la factura (no se muestra aquí)")).toBeInTheDocument();
  });

  it("AW57: opens the invoice it corrects, by link and by button, and the payment", async () => {
    const user = userEvent.setup();
    const onViewInvoice = vi.fn();
    const onViewPayment = vi.fn();
    renderWithAdminI18n(<CreditNoteDetailView {...props({ onViewInvoice, onViewPayment })} />);

    await user.click(within(screen.getByLabelText("Datos de la nota de crédito")).getByRole("link", { name: "001-002-01-00000007" }));
    await user.click(screen.getByRole("button", { name: "Ver la factura original" }));
    await user.click(screen.getByRole("button", { name: "Ver el pago de origen" }));

    expect(onViewInvoice).toHaveBeenCalledTimes(2);
    expect(onViewInvoice).toHaveBeenCalledWith("00000000-0000-4000-8000-0000000e0001");
    expect(onViewPayment).toHaveBeenCalledWith("00000000-0000-4000-8000-0000000d0001");
  });

  it("AW57: shows the notice of a note just issued", () => {
    renderWithAdminI18n(<CreditNoteDetailView {...props({ notice: { tone: "success", message: "Se emitió la nota de crédito 001-002-03-00000001." } })} />);

    expect(screen.getByText("Se emitió la nota de crédito 001-002-03-00000001.")).toBeInTheDocument();
  });

  it("AW58: shows the loading state as a skeleton with a polite status", () => {
    renderWithAdminI18n(<CreditNoteDetailView {...props({ state: { kind: "loading" } })} />);

    expect(screen.getByRole("region", { name: "Nota de crédito" })).toHaveAttribute("aria-busy", "true");
    expect(screen.getByRole("status")).toHaveTextContent("Cargando la nota de crédito.");
  });

  it("AW58: shows the error with its retry", async () => {
    const user = userEvent.setup();
    const onRetry = vi.fn();
    renderWithAdminI18n(<CreditNoteDetailView {...props({ state: { kind: "error", title: "No se pudo cargar la nota de crédito", description: "Intente de nuevo.", onRetry } })} />);

    await user.click(screen.getByRole("button", { name: "Reintentar" }));

    expect(screen.getByText("No se pudo cargar la nota de crédito")).toBeInTheDocument();
    expect(onRetry).toHaveBeenCalledOnce();
  });

  it("AW58: shows the blocked state with the way back and no retry", () => {
    renderWithAdminI18n(<CreditNoteDetailView {...props({ state: { kind: "blocked", title: "No encontramos esta nota de crédito", description: "No existe." } })} />);

    expect(screen.getByText("No encontramos esta nota de crédito")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Volver a los pagos" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Reintentar" })).not.toBeInTheDocument();
  });
});
