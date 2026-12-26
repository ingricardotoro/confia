import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { rangeContinuity, rangeWithGaps } from "../../../shared/test-support/continuity-responses.ts";
import { loadedTable, onePage } from "../../../test/form-view.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { SequenceContinuityView, type SequenceContinuityViewProps } from "./SequenceContinuityView.tsx";

// States. AW57, AW58: the continuity list rendered with props alone. Loading, error and empty are drawn by the table (`table.loading`, `table.error`, `table.empty`) and are
// covered where the list is loaded (SequenceContinuityContainer.test.tsx). Success: each range with the figures the server counted, the unjustified gaps in words (zero is the calm
// state and a defect is never told by color alone), the numbers left over named by the status of the range, and the two filters that report what the person chooses.
const CALM = rangeContinuity();
const DEFECT = rangeWithGaps(2);
const CLOSED = rangeContinuity({
  id: "00000000-0000-4000-8000-000000cc0003",
  cai: "F1F2F3-F4F5F6-F7F8F9-F0F1F2-F3F4F5-F6",
  status: "suspended",
  currentNumber: 960,
  unusedNumbers: 40,
  availableNumbers: 0,
  issued: 960,
  inForce: 960,
  voided: 0,
  justifiedVoided: 0,
});

function props(override: Partial<SequenceContinuityViewProps> = {}): SequenceContinuityViewProps {
  return {
    filters: { documentType: { value: "", onChange: vi.fn() }, status: { value: "", onChange: vi.fn() } },
    rows: [CALM, DEFECT, CLOSED],
    table: loadedTable,
    pagination: onePage,
    hrefOf: (row) => `/reports/sequence-continuity/${row.id}`,
    onOpen: vi.fn(),
    ...override,
  };
}

const rowOf = (cai: string) => within(screen.getByRole("row", { name: new RegExp(cai.slice(0, 6)) }));

describe("SequenceContinuityView", () => {
  it("AW57: states that the values are pending validation of the accountant", () => {
    renderWithAdminI18n(<SequenceContinuityView {...props()} />);

    expect(screen.getByRole("heading", { level: 2, name: "Continuidad de correlativos" })).toBeInTheDocument();
    expect(screen.getByText(/PENDIENTE DE VALIDACIÓN/)).toBeInTheDocument();
  });

  it("AW57: shows the figures the server counted, with the thousands separator and the numbers as the server sent them", () => {
    renderWithAdminI18n(<SequenceContinuityView {...props()} />);

    const calm = rowOf(CALM.cai);
    expect(calm.getByText("1 a 1,000")).toBeInTheDocument();
    expect(calm.getByText("Factura")).toBeInTheDocument();
    expect(calm.getByText("001")).toBeInTheDocument();
    expect(calm.getByText("002")).toBeInTheDocument();
    expect(calm.getAllByText("7").length).toBeGreaterThanOrEqual(2);
    expect(calm.getByText("Activo")).toBeInTheDocument();
  });

  it("AW57: tells zero unjustified gaps as the calm state, in words", () => {
    renderWithAdminI18n(<SequenceContinuityView {...props()} />);

    const calm = rowOf(CALM.cai);
    expect(calm.getByText("Sin huecos")).toBeInTheDocument();
    expect(calm.getByText("Sin defectos")).toBeInTheDocument();
    expect(calm.queryByText(/sin justificar/)).not.toBeInTheDocument();
    expect(calm.queryByText("Defecto de integridad")).not.toBeInTheDocument();
  });

  it("AW57: highlights the unjustified gaps as a severe integrity defect, with text and not by color alone", () => {
    renderWithAdminI18n(<SequenceContinuityView {...props()} />);

    const defect = rowOf(DEFECT.cai);
    expect(defect.getByText("2 huecos sin justificar")).toBeInTheDocument();
    expect(defect.getByText("Defecto de integridad")).toBeInTheDocument();
    expect(defect.queryByText("Sin huecos")).not.toBeInTheDocument();
  });

  it("AW57: says one gap in the singular", () => {
    renderWithAdminI18n(<SequenceContinuityView {...props({ rows: [rangeWithGaps(1)] })} />);

    expect(screen.getByText("1 hueco sin justificar")).toBeInTheDocument();
  });

  it("AW57: flags an integrity defect that is not a gap (a document past the counter) even when the gaps are zero", () => {
    renderWithAdminI18n(<SequenceContinuityView {...props({ rows: [rangeContinuity({ documentsBeyondCounter: 1, hasIntegrityDefect: true })] })} />);

    expect(screen.getByText("Sin huecos")).toBeInTheDocument();
    expect(screen.getByText("Defecto de integridad")).toBeInTheDocument();
  });

  it("AW57: calls the numbers left «disponibles» in an open range and «no utilizados» in a closed one, never a gap", () => {
    renderWithAdminI18n(<SequenceContinuityView {...props()} />);

    expect(rowOf(CALM.cai).getByText("993 disponibles")).toBeInTheDocument();
    expect(rowOf(CALM.cai).queryByText(/no utilizados/)).not.toBeInTheDocument();
    const closed = rowOf(CLOSED.cai);
    expect(closed.getByText("40 no utilizados")).toBeInTheDocument();
    expect(closed.queryByText(/disponibles/)).not.toBeInTheDocument();
    expect(closed.getByText("Sin huecos")).toBeInTheDocument();
    expect(closed.getByText("Suspendido")).toBeInTheDocument();
  });

  it("AW57: opens the detail from the link of the CAI, and lets a modified click open it in a new tab", async () => {
    const user = userEvent.setup();
    const onOpen = vi.fn();
    renderWithAdminI18n(<SequenceContinuityView {...props({ onOpen })} />);

    const link = rowOf(CALM.cai).getByRole("link", { name: `Ver la continuidad del rango CAI ${CALM.cai}` });
    expect(link).toHaveAttribute("href", `/reports/sequence-continuity/${CALM.id}`);
    await user.click(link);
    expect(onOpen).toHaveBeenCalledWith(CALM);
    onOpen.mockClear();
    await user.keyboard("{Control>}");
    await user.click(link);
    await user.keyboard("{/Control}");
    expect(onOpen).not.toHaveBeenCalled();
  });

  it("AW57: offers the types of document and the statuses in the filters and reports what the person chooses", async () => {
    const user = userEvent.setup();
    const onType = vi.fn();
    const onStatus = vi.fn();
    renderWithAdminI18n(
      <SequenceContinuityView {...props({ filters: { documentType: { value: "", onChange: onType }, status: { value: "", onChange: onStatus } } })} />,
    );

    const type = screen.getByRole("combobox", { name: "Tipo de documento" });
    expect(within(type).getAllByRole("option").map((option) => option.textContent)).toEqual(["Todos", "Factura", "Nota de crédito", "Nota de débito", "Recibo"]);
    await user.selectOptions(type, "credit_note");
    expect(onType).toHaveBeenCalledWith("credit_note");
    const status = screen.getByRole("combobox", { name: "Estado" });
    expect(within(status).getAllByRole("option").map((option) => option.textContent)).toEqual(["Todos", "Pendiente", "Activo", "Agotado", "Vencido", "Suspendido"]);
    await user.selectOptions(status, "expired");
    expect(onStatus).toHaveBeenCalledWith("expired");
  });

  it("AW57: asks the server for the order of the establishment and of the first number, and reports the click", async () => {
    const user = userEvent.setup();
    const onSortChange = vi.fn();
    renderWithAdminI18n(<SequenceContinuityView {...props({ table: { ...loadedTable, onSortChange } })} />);

    await user.click(screen.getByRole("button", { name: /^Rango/ }));

    expect(onSortChange).toHaveBeenCalledWith({ columnId: "rangeFrom", direction: "asc" });
  });
});
