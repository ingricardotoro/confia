import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { SequenceContinuityDetailResponse } from "@confia/contracts/admin";
import type { SequenceContinuityDetail } from "../reporting-types.ts";
import { rangeContinuity, rangeWithGaps, sequenceContinuityDetail, voidedNumber, voidedWithoutDecision } from "../../../shared/test-support/continuity-responses.ts";
import { formatInstant } from "../../../shared/format/format-date.ts";
import { loadedTable, onePage } from "../../../test/form-view.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { SequenceContinuityDetailView, type SequenceContinuityDetailViewProps } from "./SequenceContinuityDetailView.tsx";

// States. AW57, AW58: the continuity of one range rendered with props alone. Loading (a skeleton with the shape of the figures and an announcement), error (a message with a retry),
// blocked (the answer was no and will stay no: not found or no permission) and success: the verdict in words (zero unjustified gaps is calm, a defect is told with text), the figures
// the server counted, the intervals with no document and the notice when the server truncated them, and the voided numbers with the decision behind each (the code of the reason in
// words, never a text of the reason). The empty state of the voided numbers is drawn by their table and covered where the detail is loaded (SequenceContinuityDetailContainer.test.tsx).
function detailOf(override: Parameters<typeof sequenceContinuityDetail>[0] = {}): SequenceContinuityDetail {
  return SequenceContinuityDetailResponse.parse(sequenceContinuityDetail(override).body);
}

function props(override: Partial<SequenceContinuityDetailViewProps> = {}): SequenceContinuityDetailViewProps {
  return {
    state: { kind: "ready", detail: detailOf() },
    backHref: "/reports/sequence-continuity",
    onBack: vi.fn(),
    voided: { table: loadedTable, pagination: onePage },
    ...override,
  };
}

describe("SequenceContinuityDetailView", () => {
  it("AW57: announces the loading with the shape of the figures", () => {
    renderWithAdminI18n(<SequenceContinuityDetailView {...props({ state: { kind: "loading" } })} />);

    expect(screen.getByText("Cargando la continuidad del rango.")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Volver a la continuidad de correlativos" })).toBeInTheDocument();
  });

  it("AW57: tells a failed load with a retry", async () => {
    const user = userEvent.setup();
    const onRetry = vi.fn();
    renderWithAdminI18n(
      <SequenceContinuityDetailView {...props({ state: { kind: "error", title: "No se pudo cargar la continuidad del rango", description: "Intente de nuevo.", onRetry } })} />,
    );

    expect(screen.getByText("No se pudo cargar la continuidad del rango")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: /Reintentar/ }));
    expect(onRetry).toHaveBeenCalledTimes(1);
  });

  it("AW57: tells an answer that is no, with the way back", async () => {
    const user = userEvent.setup();
    const onBack = vi.fn();
    renderWithAdminI18n(<SequenceContinuityDetailView {...props({ onBack, state: { kind: "blocked", title: "No encontramos este rango", description: "Vuelva a la lista." } })} />);

    expect(screen.getByText("No encontramos este rango")).toBeInTheDocument();
    await user.click(screen.getByRole("link", { name: "Volver a la continuidad de correlativos" }));
    expect(onBack).toHaveBeenCalledTimes(1);
  });

  it("AW57: names the range, states the pending validation and tells zero gaps as the calm verdict", () => {
    const detail = detailOf();
    renderWithAdminI18n(<SequenceContinuityDetailView {...props({ state: { kind: "ready", detail } })} />);

    expect(screen.getByRole("heading", { level: 2, name: `Continuidad del rango ${detail.range.cai}` })).toBeInTheDocument();
    expect(screen.getByText(/PENDIENTE DE VALIDACIÓN/)).toBeInTheDocument();
    expect(screen.getByText("Sin huecos sin justificar")).toBeInTheDocument();
    expect(screen.queryByText("Defecto de integridad grave")).not.toBeInTheDocument();
    expect(screen.getByText("Ningún número consumido carece de documento.")).toBeInTheDocument();
  });

  it("AW57: shows the figures as the server counted them", () => {
    renderWithAdminI18n(<SequenceContinuityDetailView {...props()} />);

    const figures = within(screen.getByRole("group", { name: "Cifras del rango" }));
    expect(figures.getByText("Números autorizados").nextElementSibling).toHaveTextContent("1 a 1,000");
    expect(figures.getByText("Último número asignado").nextElementSibling).toHaveTextContent("7");
    expect(figures.getByText("Emitidos").nextElementSibling).toHaveTextContent("7");
    expect(figures.getByText("Vigentes").nextElementSibling).toHaveTextContent("6");
    expect(figures.getByText("Anulados").nextElementSibling).toHaveTextContent("1");
    expect(figures.getByText("Anulados justificados").nextElementSibling).toHaveTextContent("1");
    expect(figures.getByText("Anulados sin decisión aprobada").nextElementSibling).toHaveTextContent("0");
    expect(figures.getByText("Números sin documento").nextElementSibling).toHaveTextContent("0");
    expect(figures.getByText("Documentos posteriores al contador").nextElementSibling).toHaveTextContent("0");
    expect(figures.getByText("Huecos sin justificar").nextElementSibling).toHaveTextContent("0");
    expect(figures.getByText("Números disponibles").nextElementSibling).toHaveTextContent("993");
    expect(figures.queryByText("Números no utilizados")).not.toBeInTheDocument();
  });

  it("AW57: names the numbers left «no utilizados» in a closed range and never «disponibles»", () => {
    const closed = detailOf({ range: rangeContinuity({ status: "expired", unusedNumbers: 40, availableNumbers: 0 }) });
    renderWithAdminI18n(<SequenceContinuityDetailView {...props({ state: { kind: "ready", detail: closed } })} />);

    const figures = within(screen.getByRole("group", { name: "Cifras del rango" }));
    expect(figures.getByText("Números no utilizados").nextElementSibling).toHaveTextContent("40");
    expect(figures.queryByText("Números disponibles")).not.toBeInTheDocument();
  });

  it("AW57: highlights a gap as a severe integrity defect in words and lists its intervals", () => {
    const detail = detailOf({
      range: rangeWithGaps(3, { missingNumbers: 2, voidedWithoutDecision: 1, unjustifiedGaps: 3 }),
      gapIntervals: [
        { from: 4, to: 5, count: 2 },
        { from: 9, to: 9, count: 1 },
      ],
    });
    renderWithAdminI18n(<SequenceContinuityDetailView {...props({ state: { kind: "ready", detail } })} />);

    expect(screen.getByText("Defecto de integridad grave")).toBeInTheDocument();
    expect(screen.getByText(/Hay 3 números sin justificar\./)).toBeInTheDocument();
    expect(screen.queryByText("Sin huecos sin justificar")).not.toBeInTheDocument();
    const intervals = within(screen.getByRole("table", { name: "Números consumidos sin documento" }));
    const first = within(intervals.getAllByRole("row")[1] as HTMLElement);
    expect(first.getAllByRole("cell").map((cell) => cell.textContent)).toEqual(["4", "5", "2"]);
    expect(intervals.getAllByRole("row")).toHaveLength(3);
  });

  it("AW57: flags a document past the counter as a severe defect even with no gap", () => {
    const detail = detailOf({ range: rangeContinuity({ documentsBeyondCounter: 2, hasIntegrityDefect: true }) });
    renderWithAdminI18n(<SequenceContinuityDetailView {...props({ state: { kind: "ready", detail } })} />);

    expect(screen.getByText("Defecto de integridad grave")).toBeInTheDocument();
    expect(screen.getByText(/Hay 2 documentos con número posterior al contador\./)).toBeInTheDocument();
  });

  it("AW57: says when the intervals are truncated, and says nothing when they are not", () => {
    const intervals = Array.from({ length: 200 }, (_, index) => ({ from: index * 3 + 1, to: index * 3 + 1, count: 1 }));
    const truncated = detailOf({ range: rangeWithGaps(1000), gapIntervals: intervals, gapIntervalsTruncated: true });
    const { unmount } = renderWithAdminI18n(<SequenceContinuityDetailView {...props({ state: { kind: "ready", detail: truncated } })} />);

    expect(screen.getByText("Se listan solo los primeros 200 intervalos y hay más. Las cifras del rango siguen siendo exactas.")).toBeInTheDocument();
    unmount();
    renderWithAdminI18n(<SequenceContinuityDetailView {...props({ state: { kind: "ready", detail: detailOf({ range: rangeWithGaps(1), gapIntervals: [{ from: 4, to: 4, count: 1 }] }) } })} />);
    expect(screen.queryByText(/Se listan solo los primeros/)).not.toBeInTheDocument();
  });

  it("AW57: shows each voided number with who decided, when and the reason of the catalog, and never a text of the reason", () => {
    const detail = detailOf({
      voidedNumbers: {
        items: [
          voidedNumber({ sequenceNumber: 3, documentNumber: "001-002-01-00000003", decision: { decidedBy: "00000000-0000-4000-8000-0000000000a3", decidedAt: "2026-11-20T18:10:00Z", reasonCode: "payment_registered_in_error" } }),
          voidedWithoutDecision(),
        ],
      },
    });
    renderWithAdminI18n(<SequenceContinuityDetailView {...props({ state: { kind: "ready", detail } })} />);

    const table = within(screen.getByRole("table", { name: "Números anulados" }));
    const justified = within(table.getByRole("row", { name: /001-002-01-00000003/ }));
    expect(justified.getByText("Justificado")).toBeInTheDocument();
    expect(justified.getByText("00000000-0000-4000-8000-0000000000a3")).toBeInTheDocument();
    expect(justified.getByText("Pago registrado por error")).toBeInTheDocument();
    expect(justified.getByText(formatInstant("2026-11-20T18:10:00Z"))).toBeInTheDocument();
    const loose = within(table.getByRole("row", { name: /001-002-01-00000005/ }));
    expect(loose.getByText("Sin decisión aprobada")).toBeInTheDocument();
    expect(loose.getAllByText("—").length).toBeGreaterThanOrEqual(1);
  });

  it("AW57: reports the order the person asks for in the voided numbers", async () => {
    const user = userEvent.setup();
    const onSortChange = vi.fn();
    renderWithAdminI18n(<SequenceContinuityDetailView {...props({ voided: { table: { ...loadedTable, onSortChange }, pagination: onePage } })} />);

    await user.click(screen.getByRole("button", { name: /Correlativo/ }));

    expect(onSortChange).toHaveBeenCalledWith({ columnId: "sequenceNumber", direction: "asc" });
  });
});
