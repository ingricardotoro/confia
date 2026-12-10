import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { paymentReversal } from "../../../test/contract-responses.ts";
import { loadedTable, onePage } from "../../../test/form-view.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { PaymentReversalsView, type PaymentReversalsViewProps } from "./PaymentReversalsView.tsx";

// States. AW57, AW58: the inbox of reversal requests rendered with props alone. Loading, error and empty are drawn by the table (`table.loading`,
// `table.error`, `table.empty`) and are covered where the list is loaded. Success: each request with its student, the amount of the payment as the server
// holds it and its state in words, and a link to its detail; the status filter reports what the person chooses.
const PENDING = paymentReversal({ id: "00000000-0000-4000-8000-0000000f0001", studentCode: "EST-0001" });
const EXPIRED = paymentReversal({ id: "00000000-0000-4000-8000-0000000f0002", studentCode: null, status: "EXPIRED", amount: { amount: "230.00", currency: "HNL" } });

function props(override: Partial<PaymentReversalsViewProps> = {}): PaymentReversalsViewProps {
  return {
    filters: { status: { value: "", onChange: vi.fn() } },
    rows: [PENDING, EXPIRED],
    table: loadedTable,
    pagination: onePage,
    hrefOf: (row) => `/payments/reversals/${row.id}`,
    onOpen: vi.fn(),
    ...override,
  };
}

describe("PaymentReversalsView", () => {
  it("AW57: shows each request with its state in words and the amount as the server holds it, and opens the detail from its link", async () => {
    const user = userEvent.setup();
    const onOpen = vi.fn();
    renderWithAdminI18n(<PaymentReversalsView {...props({ onOpen })} />);

    const pending = within(screen.getByRole("row", { name: /EST-0001/ }));
    expect(pending.getByText("Pendiente de aprobación")).toBeInTheDocument();
    expect(pending.getByText("1,500.00 lempiras hondureños")).toBeInTheDocument();
    expect(pending.getByRole("link")).toHaveAttribute("href", `/payments/reversals/${PENDING.id}`);
    await user.click(pending.getByRole("link"));
    expect(onOpen).toHaveBeenCalledWith(PENDING);
  });

  it("AW57: lets the link open in a new tab with a modified click, and says a missing student in a dash", async () => {
    const user = userEvent.setup();
    const onOpen = vi.fn();
    renderWithAdminI18n(<PaymentReversalsView {...props({ onOpen })} />);

    const expired = within(screen.getAllByRole("row")[2] as HTMLElement);
    expect(expired.getByText("Vencida")).toBeInTheDocument();
    expect(expired.getByText("—")).toBeInTheDocument();
    await user.keyboard("{Control>}");
    await user.click(expired.getByRole("link"));
    await user.keyboard("{/Control}");

    expect(onOpen).not.toHaveBeenCalled();
  });

  it("AW57: offers the four states in the filter and reports what the person chooses", async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    renderWithAdminI18n(<PaymentReversalsView {...props({ filters: { status: { value: "", onChange } } })} />);

    const filter = screen.getByRole("combobox", { name: "Estado" });
    expect(within(filter).getAllByRole("option").map((option) => option.textContent)).toEqual(["Todos", "Pendiente de aprobación", "Aprobada", "Rechazada", "Vencida"]);
    await user.selectOptions(filter, "Aprobada");

    expect(onChange).toHaveBeenCalledWith("APPROVED");
  });
});
