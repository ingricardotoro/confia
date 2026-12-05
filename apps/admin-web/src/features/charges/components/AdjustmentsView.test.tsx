import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { adjustmentRequest } from "../../../test/contract-responses.ts";
import { loadedTable, onePage } from "../../../test/form-view.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { AdjustmentsView, type AdjustmentsViewProps } from "./AdjustmentsView.tsx";

// States. AW57, AW58: the inbox of adjustment requests rendered with props alone. Loading, error and empty are drawn by the table (`table.loading`,
// `table.error`, `table.empty`) and are covered where the list is loaded. Success: each request with its student, concept, month, amount as the server
// computed it and state in words, and a link to its detail; the status filter reports what the person chooses.
const PENDING = adjustmentRequest({ id: "00000000-0000-4000-8000-0000000f0001", studentCode: "EST-0001" });
const EXPIRED = adjustmentRequest({ id: "00000000-0000-4000-8000-0000000f0002", studentCode: "EST-0002", status: "EXPIRED", conceptName: null, conceptCode: null });

function props(override: Partial<AdjustmentsViewProps> = {}): AdjustmentsViewProps {
  return {
    filters: { status: { value: "", onChange: vi.fn() } },
    rows: [PENDING, EXPIRED],
    table: loadedTable,
    pagination: onePage,
    hrefOf: (row) => `/charges/adjustments/${row.id}`,
    onOpen: vi.fn(),
    ...override,
  };
}

describe("AdjustmentsView", () => {
  it("AW57: shows each request with its state in words and the amount as the server computed it, and opens the detail from its link", async () => {
    const user = userEvent.setup();
    const onOpen = vi.fn();
    renderWithAdminI18n(<AdjustmentsView {...props({ onOpen })} />);

    const pending = within(screen.getByRole("row", { name: /EST-0001/ }));
    expect(pending.getByText("Pendiente de aprobación")).toBeInTheDocument();
    expect(pending.getByText("Mensualidad")).toBeInTheDocument();
    expect(pending.getByText("100.00 lempiras hondureños")).toBeInTheDocument();
    expect(pending.getByText("2027-02")).toBeInTheDocument();
    expect(pending.getByRole("link")).toHaveAttribute("href", `/charges/adjustments/${PENDING.id}`);
    await user.click(pending.getByRole("link"));
    expect(onOpen).toHaveBeenCalledWith(PENDING);
    const expired = within(screen.getByRole("row", { name: /EST-0002/ }));
    expect(expired.getByText("Vencida")).toBeInTheDocument();
    expect(expired.getByText("—")).toBeInTheDocument();
  });

  it("AW57: reports the status the person chooses, with the four states to choose from", async () => {
    const user = userEvent.setup();
    const onStatus = vi.fn();
    renderWithAdminI18n(<AdjustmentsView {...props({ filters: { status: { value: "", onChange: onStatus } } })} />);

    const select = screen.getByLabelText("Estado");
    expect(within(select).getAllByRole("option").map((option) => option.textContent)).toEqual(["Todos", "Pendiente de aprobación", "Aprobada", "Rechazada", "Vencida"]);
    await user.selectOptions(select, "Vencida");

    expect(onStatus).toHaveBeenCalledWith("EXPIRED");
  });

  it("AW57: tells the result of the last action in a polite region", () => {
    renderWithAdminI18n(<AdjustmentsView {...props({ notice: { tone: "success", message: "Se aprobó el ajuste." } })} />);

    expect(screen.getByText("Se aprobó el ajuste.")).toBeInTheDocument();
  });
});
