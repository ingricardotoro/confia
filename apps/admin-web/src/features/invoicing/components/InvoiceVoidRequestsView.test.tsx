import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { invoiceVoidRequestBody } from "../../../shared/test-support/invoice-responses.ts";
import { loadedTable, onePage } from "../../../test/form-view.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { InvoiceVoidRequestsView, type InvoiceVoidRequestsViewProps } from "./InvoiceVoidRequestsView.tsx";

// States. AW57, AW58: the inbox of void requests rendered with props alone. Loading, error and empty are drawn by the table (`table.loading`, `table.error`, `table.empty`) and are
// covered where the list is loaded. Success: each request with its invoice as a link to its detail, the reason in words and its state in words; the status filter reports what the
// person chooses.
const PENDING = invoiceVoidRequestBody({ id: "00000000-0000-4000-8000-0000000f0001", invoiceNumber: "001-002-01-00000007" });
const EXPIRED = invoiceVoidRequestBody({ id: "00000000-0000-4000-8000-0000000f0002", invoiceNumber: "001-002-01-00000008", status: "EXPIRED", reason: "other" });

function props(override: Partial<InvoiceVoidRequestsViewProps> = {}): InvoiceVoidRequestsViewProps {
  return {
    filters: { status: { value: "", onChange: vi.fn() } },
    rows: [PENDING, EXPIRED],
    table: loadedTable,
    pagination: onePage,
    hrefOf: (row) => `/invoicing/void-requests/${row.id}`,
    onOpen: vi.fn(),
    ...override,
  };
}

describe("InvoiceVoidRequestsView", () => {
  it("AW57: shows each request with its reason and state in words, and opens the detail from the link of its invoice", async () => {
    const user = userEvent.setup();
    const onOpen = vi.fn();
    renderWithAdminI18n(<InvoiceVoidRequestsView {...props({ onOpen })} />);

    const pending = within(screen.getByRole("row", { name: /001-002-01-00000007/ }));
    expect(pending.getByText("Pendiente de decisión")).toBeInTheDocument();
    expect(pending.getByText("Factura emitida por error")).toBeInTheDocument();
    const link = pending.getByRole("link", { name: "Ver la solicitud de anulación de la factura 001-002-01-00000007" });
    expect(link).toHaveAttribute("href", `/invoicing/void-requests/${PENDING.id}`);
    await user.click(link);
    expect(onOpen).toHaveBeenCalledWith(PENDING);
  });

  it("AW57: lets the link open in a new tab with a modified click", async () => {
    const user = userEvent.setup();
    const onOpen = vi.fn();
    renderWithAdminI18n(<InvoiceVoidRequestsView {...props({ onOpen })} />);

    const expired = within(screen.getByRole("row", { name: /001-002-01-00000008/ }));
    expect(expired.getByText("Vencida")).toBeInTheDocument();
    await user.keyboard("{Control>}");
    await user.click(expired.getByRole("link"));
    await user.keyboard("{/Control}");

    expect(onOpen).not.toHaveBeenCalled();
  });

  it("AW57: offers the four states in the filter and reports what the person chooses", async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    renderWithAdminI18n(<InvoiceVoidRequestsView {...props({ filters: { status: { value: "", onChange } } })} />);

    const filter = screen.getByRole("combobox", { name: "Estado" });
    expect(within(filter).getAllByRole("option").map((option) => option.textContent)).toEqual(["Todos", "Pendiente de decisión", "Aprobada", "Rechazada", "Vencida"]);
    await user.selectOptions(filter, "Aprobada");

    expect(onChange).toHaveBeenCalledWith("APPROVED");
  });
});
