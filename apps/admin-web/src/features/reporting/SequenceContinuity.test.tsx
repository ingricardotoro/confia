import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";
import { problem } from "../../test/contract-responses.ts";
import { installMswServer, requests, route } from "../../test/msw-server.ts";
import { renderFeature } from "../../test/render-feature.tsx";
import { rangeContinuity, rangeContinuityPage, rangeWithGaps, sequenceContinuityDetail, voidedNumber, voidedWithoutDecision } from "../../shared/test-support/continuity-responses.ts";
import { reportingFeature } from "./feature.tsx";

// The fiscal sequence continuity over the real routes, the real query layer and the real transport: the list as the server pages, filters and orders it (all of it in the address, and
// every change a new request to the server), the four states of the list and of the detail (loading, empty, error, success), the gaps told in words, the notice of a truncated list of
// intervals, the voided numbers as a server page with the code of the reason in words, and that nothing is ever written (no request but a read, no Idempotency-Key). Fictitious data only.
installMswServer();

const LIST = "/api/v1/invoicing/sequence-continuity";
const CALM = rangeContinuity();
const DEFECT = rangeWithGaps(2);
const TIMEOUT = { timeout: 10_000 };
const reads = () => requests().filter((sent) => sent.path === LIST);
const lastQuery = () => new URLSearchParams(reads().at(-1)?.search ?? "");

function render(path: string) {
  return renderFeature(reportingFeature, path);
}

async function openList(rows: readonly unknown[] = [CALM, DEFECT], path = "/reports/sequence-continuity", total = rows.length) {
  route("get", LIST, rangeContinuityPage(rows, { total }));
  const rendered = render(path);
  await screen.findByRole("heading", { level: 2, name: "Continuidad de correlativos" }, TIMEOUT);
  const table = await screen.findByRole("table", { name: "Continuidad de correlativos por rango CAI" }, TIMEOUT);
  await waitFor(() => {
    expect(table).not.toHaveAttribute("aria-busy", "true");
  }, TIMEOUT);
  return rendered;
}

describe("the continuity list", () => {
  it("asks the server for the first page in its own order, and shows the ranges with the gaps in words", async () => {
    await openList();

    expect(Object.fromEntries(lastQuery())).toEqual({ page: "0", size: "25" });
    const calm = within(await screen.findByRole("row", { name: /A1B2C3/ }));
    expect(calm.getByText("Sin huecos")).toBeInTheDocument();
    const defect = within(screen.getByRole("row", { name: /B1B2C3/ }));
    expect(defect.getByText("2 huecos sin justificar")).toBeInTheDocument();
    expect(screen.getByText(/PENDIENTE DE VALIDACIÓN/)).toBeInTheDocument();
  });

  it("sends the paging, the order and both filters of the address to the server, and filters nothing in the browser", async () => {
    await openList([CALM], "/reports/sequence-continuity?documentType=credit_note&status=suspended&page=2&pageSize=50&sort=rangeFrom:desc", 120);

    expect(Object.fromEntries(lastQuery())).toEqual({ page: "1", size: "50", sort: "rangeFrom,desc", documentType: "credit_note", status: "suspended" });
    // The server answered a range of another type and status than the filters: the browser shows what it was given.
    expect(await screen.findByRole("row", { name: /A1B2C3/ })).toBeInTheDocument();
  });

  it("writes the filter in the address, goes back to the first page and asks the server again", async () => {
    const user = userEvent.setup();
    const { router } = await openList([CALM], "/reports/sequence-continuity?page=3");
    route("get", LIST, rangeContinuityPage([DEFECT], { total: 1 }));

    await user.selectOptions(screen.getByRole("combobox", { name: "Estado" }), "expired");

    await waitFor(() => {
      expect(lastQuery().get("status")).toBe("expired");
    });
    expect(lastQuery().get("page")).toBe("0");
    expect(router.state.location.searchStr).toContain("status=expired");
    expect(router.state.location.searchStr).not.toContain("page=3");
    expect(await screen.findByRole("row", { name: /B1B2C3/ })).toBeInTheDocument();
  });

  it("asks the server for the type of document the person chooses", async () => {
    const user = userEvent.setup();
    const { router } = await openList();

    await user.selectOptions(screen.getByRole("combobox", { name: "Tipo de documento" }), "credit_note");

    await waitFor(() => {
      expect(lastQuery().get("documentType")).toBe("credit_note");
    });
    expect(router.state.location.searchStr).toContain("documentType=credit_note");
  });

  it("asks the server for the order of a column, and for the next page", async () => {
    const user = userEvent.setup();
    const { router } = await openList([CALM], "/reports/sequence-continuity", 80);

    await user.click(screen.getByRole("button", { name: /^Rango/ }));
    await waitFor(() => {
      expect(lastQuery().get("sort")).toBe("rangeFrom,asc");
    });
    expect(router.state.location.searchStr).toContain("sort=rangeFrom");
    await user.click(screen.getByRole("button", { name: /Siguiente/ }));

    await waitFor(() => {
      expect(lastQuery().get("page")).toBe("1");
    });
    expect(router.state.location.searchStr).toContain("page=2");
  });

  it("opens the detail of a range from its CAI", async () => {
    const user = userEvent.setup();
    const { router } = await openList();
    route("get", `${LIST}/${CALM.id}`, sequenceContinuityDetail());

    await user.click(screen.getByRole("link", { name: `Ver la continuidad del rango CAI ${CALM.cai}` }));

    await waitFor(() => {
      expect(router.state.location.pathname).toBe(`/reports/sequence-continuity/${CALM.id}`);
    });
  });

  it("leads the address of the area to the report", async () => {
    route("get", LIST, rangeContinuityPage([CALM]));
    const { router } = render("/reports");

    await screen.findByRole("table", { name: "Continuidad de correlativos por rango CAI" }, TIMEOUT);
    expect(router.state.location.pathname).toBe("/reports/sequence-continuity");
  });

  it("shows the loading state with the shape of the table before any row arrives", async () => {
    route("get", LIST, rangeContinuityPage([CALM]));
    render("/reports/sequence-continuity");

    expect(await screen.findByRole("table", { name: "Continuidad de correlativos por rango CAI" }, TIMEOUT)).toHaveAttribute("aria-busy", "true");
  });

  it("shows the empty state, with a way to read the list again and no way to create", async () => {
    await openList([]);

    expect(screen.getByText("Todavía no hay rangos CAI que revisar")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Actualizar la lista" })).toBeInTheDocument();
  });

  it("shows no matches, not the empty state, when the filters leave nothing, and clears them", async () => {
    const user = userEvent.setup();
    await openList([], "/reports/sequence-continuity?status=exhausted");

    expect(screen.getByText("Ningún registro coincide con los filtros")).toBeInTheDocument();
    route("get", LIST, rangeContinuityPage([CALM]));
    await user.click(screen.getByRole("button", { name: "Quitar filtros" }));

    await waitFor(() => {
      expect(lastQuery().has("status")).toBe(false);
    });
    expect(await screen.findByRole("row", { name: /A1B2C3/ })).toBeInTheDocument();
  });

  it("shows the error state with a message that can be acted on, and loads the list on retry", async () => {
    const user = userEvent.setup();
    route("get", LIST, problem("internal-error", 500, { traceId: "trace-9" }), rangeContinuityPage([CALM]));
    render("/reports/sequence-continuity");

    expect(await screen.findByText("No se pudo cargar la continuidad de correlativos", undefined, TIMEOUT)).toBeInTheDocument();
    expect(screen.getByText(/Identificador para soporte: trace-9/)).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Reintentar" }));

    expect(await screen.findByRole("row", { name: /A1B2C3/ })).toBeInTheDocument();
  });

  it("reads and never writes: every request is a GET and none carries an Idempotency-Key", async () => {
    await openList();

    expect(requests().length).toBeGreaterThan(0);
    expect(requests().every((sent) => sent.method === "GET" && sent.headers.get("Idempotency-Key") === null)).toBe(true);
  });
});

describe("the continuity of one range", () => {
  const DETAIL = `${LIST}/${CALM.id}`;

  async function openDetail(body = sequenceContinuityDetail(), path = `/reports/sequence-continuity/${CALM.id}`) {
    route("get", DETAIL, body);
    const rendered = render(path);
    await screen.findByRole("heading", { level: 2, name: `Continuidad del rango ${CALM.cai}` }, TIMEOUT);
    return rendered;
  }
  const detailReads = () => requests().filter((sent) => sent.path === DETAIL);
  const lastDetailQuery = () => new URLSearchParams(detailReads().at(-1)?.search ?? "");

  it("shows the verdict, the figures and the voided number with the decision behind it", async () => {
    await openDetail();

    expect(Object.fromEntries(lastDetailQuery())).toEqual({ page: "0", size: "25" });
    expect(screen.getByText("Sin huecos sin justificar")).toBeInTheDocument();
    const table = within(screen.getByRole("table", { name: "Números anulados" }));
    const row = within(table.getByRole("row", { name: /001-002-01-00000003/ }));
    expect(row.getByText("Justificado")).toBeInTheDocument();
    expect(row.getByText("Factura emitida por error")).toBeInTheDocument();
    expect(screen.queryByText(/receptor equivocado/)).not.toBeInTheDocument();
  });

  it("tells a gap as a severe defect, with its intervals and the notice when the server truncated them", async () => {
    const intervals = Array.from({ length: 200 }, (_, index) => ({ from: index * 3 + 1, to: index * 3 + 1, count: 1 }));
    await openDetail(sequenceContinuityDetail({ range: rangeWithGaps(1000, { id: CALM.id, cai: CALM.cai }), gapIntervals: intervals, gapIntervalsTruncated: true }));

    expect(screen.getByText("Defecto de integridad grave")).toBeInTheDocument();
    expect(screen.getByText("Se listan solo los primeros 200 intervalos y hay más. Las cifras del rango siguen siendo exactas.")).toBeInTheDocument();
  });

  it("shows a voided number with no approved decision as unjustified", async () => {
    await openDetail(
      sequenceContinuityDetail({ range: rangeWithGaps(1, { id: CALM.id, cai: CALM.cai, voidedWithoutDecision: 1, missingNumbers: 0 }), voidedNumbers: { items: [voidedWithoutDecision()] } }),
    );

    const row = within(screen.getByRole("row", { name: /001-002-01-00000005/ }));
    expect(row.getByText("Sin decisión aprobada")).toBeInTheDocument();
  });

  it("asks the server for the page and the order of the voided numbers, which the address holds", async () => {
    const user = userEvent.setup();
    const items = [voidedNumber()];
    const { router } = await openDetail(sequenceContinuityDetail({ voidedNumbers: { items, total: 60, size: 25 } }));

    // The server's own order is ascending by number, which the header shows: a click asks for the other one.
    await user.click(screen.getByRole("button", { name: /Correlativo/ }));
    await waitFor(() => {
      expect(lastDetailQuery().get("sort")).toBe("sequenceNumber,desc");
    });
    expect(router.state.location.searchStr).toContain("sort=sequenceNumber");
    await user.click(screen.getByRole("button", { name: /Siguiente/ }));

    await waitFor(() => {
      expect(lastDetailQuery().get("page")).toBe("1");
    });
    expect(router.state.location.searchStr).toContain("page=2");
  });

  it("sends the page and the order of the address to the server", async () => {
    await openDetail(sequenceContinuityDetail({ voidedNumbers: { total: 60 } }), `/reports/sequence-continuity/${CALM.id}?page=2&sort=sequenceNumber:desc`);

    expect(Object.fromEntries(lastDetailQuery())).toEqual({ page: "1", size: "25", sort: "sequenceNumber,desc" });
  });

  it("shows the empty state of the voided numbers of a range that has none", async () => {
    await openDetail(sequenceContinuityDetail({ voidedNumbers: { items: [], total: 0 } }));

    expect(screen.getByText("Este rango no tiene números anulados")).toBeInTheDocument();
  });

  it("shows the loading state with an announcement before the figures arrive", async () => {
    route("get", DETAIL, sequenceContinuityDetail());
    render(`/reports/sequence-continuity/${CALM.id}`);

    expect(await screen.findByText("Cargando la continuidad del rango.")).toBeInTheDocument();
    await screen.findByRole("heading", { level: 2, name: `Continuidad del rango ${CALM.cai}` }, TIMEOUT);
  });

  it("says plainly that the range does not exist (404), with the way back to the list", async () => {
    const user = userEvent.setup();
    route("get", DETAIL, problem("resource-not-found", 404));
    const { router } = render(`/reports/sequence-continuity/${CALM.id}`);

    expect(await screen.findByText("No encontramos este rango", undefined, TIMEOUT)).toBeInTheDocument();
    await user.click(screen.getByRole("link", { name: "Volver a la continuidad de correlativos" }));
    await waitFor(() => {
      expect(router.state.location.pathname).toBe("/reports/sequence-continuity");
    });
  });

  it("says plainly that the account has no access (403)", async () => {
    route("get", DETAIL, problem("forbidden", 403));
    render(`/reports/sequence-continuity/${CALM.id}`);

    expect(await screen.findByText("No tiene acceso a este reporte", undefined, TIMEOUT)).toBeInTheDocument();
  });

  it("shows the error state with a retry that loads the figures", async () => {
    const user = userEvent.setup();
    route("get", DETAIL, problem("internal-error", 500, { traceId: "trace-7" }), sequenceContinuityDetail());
    render(`/reports/sequence-continuity/${CALM.id}`);

    expect(await screen.findByText("No se pudo cargar la continuidad del rango", undefined, TIMEOUT)).toBeInTheDocument();
    expect(screen.getByText(/Identificador para soporte: trace-7/)).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Reintentar" }));

    expect(await screen.findByRole("heading", { level: 2, name: `Continuidad del rango ${CALM.cai}` })).toBeInTheDocument();
  });

  it("reads and never writes", async () => {
    await openDetail();

    expect(requests().every((sent) => sent.method === "GET" && sent.headers.get("Idempotency-Key") === null)).toBe(true);
  });
});
