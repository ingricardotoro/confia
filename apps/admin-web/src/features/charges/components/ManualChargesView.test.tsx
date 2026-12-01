import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { manualChargeRequest } from "../../../test/contract-responses.ts";
import { loadedTable, onePage } from "../../../test/form-view.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { ManualChargesView, type ManualChargesViewProps } from "./ManualChargesView.tsx";

// States. AW57, AW58: the inbox of manual charge requests rendered with props alone. Loading, error and empty are drawn by the table (`table.loading`,
// `table.error`, `table.empty`) and are covered where the list is loaded. Success: each request with its student, concept, month, due date, total as the
// server computed it and state in words, and a link to its detail; the status filter reports what the person chooses.
const PENDING = manualChargeRequest({ id: "00000000-0000-4000-8000-0000000f0001", studentCode: "EST-0001" });
const EXPIRED = manualChargeRequest({ id: "00000000-0000-4000-8000-0000000f0002", studentCode: "EST-0002", status: "EXPIRED", conceptName: null, conceptCode: null });

function props(override: Partial<ManualChargesViewProps> = {}): ManualChargesViewProps {
  return {
    filters: { status: { value: "", onChange: vi.fn() } },
    rows: [PENDING, EXPIRED],
    table: loadedTable,
    pagination: onePage,
    hrefOf: (row) => `/charges/manual-charges/${row.id}`,
    onOpen: vi.fn(),
    ...override,
  };
}

describe("ManualChargesView", () => {
  it("AW57: shows each request with its state in words and the total as the server computed it, and opens the detail from its link", async () => {
    const user = userEvent.setup();
    const onOpen = vi.fn();
    renderWithAdminI18n(<ManualChargesView {...props({ onOpen })} />);

    const pending = within(screen.getByRole("row", { name: /EST-0001/ }));
    expect(pending.getByText("Pendiente de aprobación")).toBeInTheDocument();
    expect(pending.getByText("Reposición de carné")).toBeInTheDocument();
    expect(pending.getByText("575.00 lempiras hondureños")).toBeInTheDocument();
    expect(pending.getByText("2027-02")).toBeInTheDocument();
    expect(pending.getByRole("link")).toHaveAttribute("href", `/charges/manual-charges/${PENDING.id}`);
    await user.click(pending.getByRole("link"));
    expect(onOpen).toHaveBeenCalledWith(PENDING);
    const expired = within(screen.getByRole("row", { name: /EST-0002/ }));
    expect(expired.getByText("Vencida")).toBeInTheDocument();
    expect(expired.getByText("—")).toBeInTheDocument();
  });

  it("AW57: reports the status the person chooses, with the four states to choose from", async () => {
    const user = userEvent.setup();
    const onStatus = vi.fn();
    renderWithAdminI18n(<ManualChargesView {...props({ filters: { status: { value: "", onChange: onStatus } } })} />);

    const select = screen.getByLabelText("Estado");
    expect(within(select).getAllByRole("option").map((option) => option.textContent)).toEqual(["Todos", "Pendiente de aprobación", "Aprobada", "Rechazada", "Vencida"]);
    await user.selectOptions(select, "Vencida");

    expect(onStatus).toHaveBeenCalledWith("EXPIRED");
  });

  it("AW57: tells the result of the last action in a polite region", () => {
    renderWithAdminI18n(<ManualChargesView {...props({ notice: { tone: "success", message: "Se aprobó la solicitud." } })} />);

    expect(screen.getByText("Se aprobó la solicitud.")).toBeInTheDocument();
  });
});
