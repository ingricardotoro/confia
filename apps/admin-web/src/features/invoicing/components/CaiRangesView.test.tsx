import { fireEvent, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { caiRange, caiRangeConsumption } from "../../../test/contract-responses.ts";
import { loadedTable, onePage } from "../../../test/form-view.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { CaiRangesView, type CaiRangesViewProps } from "./CaiRangesView.tsx";

// States. AW57, AW58: the table of CAI ranges rendered with props alone. Loading: `table.loading`. Error and empty: `table.error` and
// `table.empty`, drawn by the table in place of its body. Success: an active range with a warning and a pending one with none, each with the
// consumption, the days and the level exactly as the server computed them.
const ROWS = [
  caiRange({
    id: "00000000-0000-4000-8000-0000000c0001",
    cai: "AAAA11-BBBB22",
    status: "active",
    consumption: caiRangeConsumption({ consumed: 700, remaining: 300, percentConsumed: "70.00", daysRemaining: 45, alertLevel: "warning" }),
  }),
  caiRange({ id: "00000000-0000-4000-8000-0000000c0002", cai: "CCCC33-DDDD44", status: "pending", documentType: "receipt" }),
];

function props(override: Partial<CaiRangesViewProps> = {}): CaiRangesViewProps {
  return {
    rows: ROWS,
    table: loadedTable,
    pagination: onePage,
    filters: { status: { value: "", onChange: vi.fn() } },
    hrefOf: (row) => `/invoicing/cai-ranges/${row.id}`,
    onOpen: vi.fn(),
    onCreate: vi.fn(),
    ...override,
  };
}

describe("CaiRangesView", () => {
  it("shows the columns of the range and, for each row, what the server computed in text", () => {
    renderWithAdminI18n(<CaiRangesView {...props()} />);

    expect(screen.getAllByRole("columnheader").map((header) => header.textContent)).toEqual([
      "CAI",
      "Tipo de documento",
      "Establecimiento",
      "Punto de emisión",
      "Rango",
      "Estado",
      "Consumo",
      "Autorizado el",
      "Fecha límite de emisión",
      "Días restantes",
      "Alerta",
      "Registrado el",
    ]);
    const first = within(screen.getByRole("row", { name: /AAAA11-BBBB22/ }));
    expect(first.getByText("70.00 % consumido")).toBeInTheDocument();
    expect(first.getByText("45 días")).toBeInTheDocument();
    expect(first.getByText("Advertencia")).toBeInTheDocument();
    expect(within(screen.getByRole("row", { name: /CCCC33-DDDD44/ })).getByText("Recibo")).toBeInTheDocument();
  });

  it("makes the CAI a link to the detail that the router follows on a plain click only", () => {
    const onOpen = vi.fn();
    renderWithAdminI18n(<CaiRangesView {...props({ onOpen })} />);
    const link = screen.getByRole("link", { name: "CCCC33-DDDD44" });

    expect(link).toHaveAttribute("href", "/invoicing/cai-ranges/00000000-0000-4000-8000-0000000c0002");
    fireEvent.click(link, { metaKey: true });
    expect(onOpen).not.toHaveBeenCalled();
    fireEvent.click(link);
    expect(onOpen).toHaveBeenCalledWith(ROWS[1]);
  });

  it("offers the five statuses as a filter and reports the choice", async () => {
    const user = userEvent.setup();
    const filters = { status: { value: "", onChange: vi.fn() } };
    renderWithAdminI18n(<CaiRangesView {...props({ filters })} />);
    const select = within(screen.getByRole("group", { name: "Filtros" })).getByLabelText("Estado");

    expect(within(select).getAllByRole("option").map((option) => option.textContent)).toEqual(["Todos", "Pendiente", "Activo", "Agotado", "Vencido", "Suspendido"]);
    await user.selectOptions(select, "expired");

    expect(filters.status.onChange).toHaveBeenCalledWith("expired");
  });

  it("draws the register action as a link to the registration screen, only when the container passes it", async () => {
    const user = userEvent.setup();
    const onCreate = vi.fn();
    const { rerender } = renderWithAdminI18n(<CaiRangesView {...props({ onCreate, createHref: "/invoicing/cai-ranges/new?status=active" })} />);

    const link = screen.getByRole("link", { name: "Registrar rango" });
    expect(link).toHaveAttribute("href", "/invoicing/cai-ranges/new?status=active");
    await user.click(link);
    expect(onCreate).toHaveBeenCalledTimes(1);

    rerender(<CaiRangesView {...props({ onCreate: undefined, createHref: undefined })} />);
    expect(screen.queryByRole("link", { name: "Registrar rango" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Registrar rango" })).not.toBeInTheDocument();
  });

  it("the loading state shows a busy table, the error state a retry, and the empty state the way forward", () => {
    const { rerender } = renderWithAdminI18n(<CaiRangesView {...props({ rows: [], table: { ...loadedTable, loading: true } })} />);
    expect(screen.getByRole("table")).toHaveAttribute("aria-busy", "true");

    rerender(<CaiRangesView {...props({ rows: [], table: { ...loadedTable, error: { title: "No se pudo cargar", onRetry: vi.fn() } } })} />);
    expect(screen.getByRole("button", { name: "Reintentar" })).toBeInTheDocument();

    rerender(<CaiRangesView {...props({ rows: [] })} />);
    expect(screen.getByText("vacío")).toBeInTheDocument();
  });

});
