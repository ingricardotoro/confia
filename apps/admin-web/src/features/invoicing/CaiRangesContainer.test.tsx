import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";
import { PERMISSION_CODES } from "../../shared/permissions/permission-codes.ts";
import { caiRange, caiRangeConsumption, caiRangePage, caiRangeRecord, problem } from "../../test/contract-responses.ts";
import { installMswServer, requests, route } from "../../test/msw-server.ts";
import { renderFeature } from "../../test/render-feature.tsx";
import { invoicingFeature } from "./feature.tsx";

// The CAI ranges list over the real route, the real query layer and the real transport: the list as the server serves it (status, order and
// page on the server and in the address), what each row shows of the consumption the server computed, the way to the registration screen behind
// `invoicing:configure`, and the states of the load. The ranges here are fictitious.
installMswServer();

const RANGES = "/api/v1/invoicing/cai-ranges";
const TIMEOUT = { timeout: 10_000 };

const RANGE_A = caiRange({
  id: "00000000-0000-4000-8000-0000000c0001",
  cai: "AAAA11-BBBB22",
  status: "active",
  documentType: "invoice",
  establishmentCode: "001",
  emissionPointCode: "002",
  rangeFrom: 1,
  rangeTo: 1000,
  currentNumber: 700,
  consumption: caiRangeConsumption({ total: 1000, consumed: 700, remaining: 300, percentConsumed: "70.00", daysRemaining: 45, consumptionLevel: "informative", deadlineLevel: "warning", alertLevel: "warning" }),
});
const RANGE_B = caiRange({
  id: "00000000-0000-4000-8000-0000000c0002",
  cai: "CCCC33-DDDD44",
  status: "pending",
  documentType: "credit_note",
  establishmentCode: "003",
  emissionPointCode: "004",
  rangeFrom: 2001,
  rangeTo: 3000,
  currentNumber: 2000,
});

const gets = () => requests().filter((sent) => sent.method === "GET" && sent.path === RANGES);
const lastQuery = () => new URLSearchParams(gets().at(-1)?.search ?? "");
const without = (code: string) => PERMISSION_CODES.filter((candidate) => candidate !== code);

function render(path: string, permissions?: readonly string[]) {
  return renderFeature(invoicingFeature, path, permissions === undefined ? {} : { permissions });
}

async function openList(rows: unknown[] = [RANGE_A, RANGE_B], path = "/invoicing/cai-ranges", permissions?: readonly string[], paging?: { total?: number }) {
  route("get", RANGES, caiRangePage(rows, paging));
  const rendered = render(path, permissions);
  const table = await screen.findByRole("table", { name: "Rangos CAI de la institución" }, TIMEOUT);
  await waitFor(() => {
    expect(table).not.toHaveAttribute("aria-busy");
  }, TIMEOUT);
  return rendered;
}

describe("the list of CAI ranges", () => {
  it("is the view of the area, shows the range in text and asks the server for the first page", async () => {
    await openList();

    expect(screen.getByRole("heading", { level: 1, name: "Facturación" })).toBeInTheDocument();
    expect(screen.getByRole("heading", { level: 2, name: "Rangos CAI" })).toBeInTheDocument();
    const row = screen.getByRole("row", { name: /AAAA11-BBBB22/ });
    expect(within(row).getByRole("link", { name: "AAAA11-BBBB22" })).toBeInTheDocument();
    expect(within(row).getByText("Factura")).toBeInTheDocument();
    expect(within(row).getByText("001")).toBeInTheDocument();
    expect(within(row).getByText("002")).toBeInTheDocument();
    expect(within(row).getByText("1 a 1,000")).toBeInTheDocument();
    expect(within(row).getByText("Activo")).toBeInTheDocument();
    expect(lastQuery().get("page")).toBe("0");
    expect(lastQuery().get("size")).toBe("25");
    expect(lastQuery().has("status")).toBe(false);
    expect(lastQuery().has("sort")).toBe(false);
  });

  it("shows the consumption the server computed: a bar with its name and value text, the percentage in writing, the days and the level in text", async () => {
    await openList();

    const row = screen.getByRole("row", { name: /AAAA11-BBBB22/ });
    const bar = within(row).getByRole("progressbar", { name: "Consumo del rango AAAA11-BBBB22" });
    expect(bar).toHaveAttribute("value", "70");
    expect(bar).toHaveAttribute("max", "100");
    expect(bar).toHaveAttribute("aria-valuetext", "70.00 % consumido: 700 de 1,000 números");
    expect(within(row).getByText("70.00 % consumido")).toBeInTheDocument();
    expect(within(row).getByText("45 días")).toBeInTheDocument();
    expect(within(row).getByText("Advertencia")).toBeInTheDocument();
    expect(within(screen.getByRole("row", { name: /CCCC33-DDDD44/ })).getByText("Sin alerta")).toBeInTheDocument();
  });

  it("asks the server for the order of the sortable columns and keeps it in the address", async () => {
    const user = userEvent.setup();
    const { router } = await openList();

    await user.click(screen.getByRole("button", { name: "Autorizado el" }));

    await waitFor(() => {
      expect(lastQuery().get("sort")).toBe("authorizedOn,asc");
    });
    expect(decodeURIComponent(router.state.location.searchStr)).toContain("sort=authorizedOn:asc");
    await user.click(screen.getByRole("button", { name: "Registrado el" }));
    await waitFor(() => {
      expect(lastQuery().get("sort")).toBe("createdAt,asc");
    });
  });

  it("filters by status on the server and writes it in the address", async () => {
    const user = userEvent.setup();
    const { router } = await openList();

    await user.selectOptions(within(screen.getByRole("group", { name: "Filtros" })).getByLabelText("Estado"), "expired");

    await waitFor(() => {
      expect(lastQuery().get("status")).toBe("expired");
    });
    expect(router.state.location.searchStr).toContain("status=expired");
  });

  it("opens a shared link with its page, status and order applied", async () => {
    await openList([RANGE_A], "/invoicing/cai-ranges?status=suspended&sort=createdAt:desc&page=2", undefined, { total: 60 });

    expect(lastQuery().get("page")).toBe("1");
    expect(lastQuery().get("status")).toBe("suspended");
    expect(lastQuery().get("sort")).toBe("createdAt,desc");
    expect(screen.getByLabelText("Estado", { selector: "select" })).toHaveValue("suspended");
  });

  it("asks the server for the next page, and never filters or pages the rows it already has", async () => {
    const user = userEvent.setup();
    const { router } = await openList([RANGE_A], "/invoicing/cai-ranges", undefined, { total: 60 });
    route("get", RANGES, caiRangePage([RANGE_B], { page: 1, total: 60 }));

    await user.click(screen.getByRole("button", { name: /Siguiente/ }));

    await waitFor(() => {
      expect(lastQuery().get("page")).toBe("1");
    });
    expect(router.state.location.searchStr).toContain("page=2");
    expect(await screen.findByRole("row", { name: /CCCC33-DDDD44/ })).toBeInTheDocument();
  });

  it("opens the detail of a range from its CAI", async () => {
    const user = userEvent.setup();
    const { router } = await openList();
    route("get", `${RANGES}/${RANGE_B.id}`, caiRangeRecord(RANGE_B));

    await user.click(screen.getByRole("link", { name: "CCCC33-DDDD44" }));

    await waitFor(() => {
      expect(router.state.location.pathname).toBe(`/invoicing/cai-ranges/${RANGE_B.id}`);
    });
  });

  it("leads the address of the area to the ranges", async () => {
    route("get", RANGES, caiRangePage([RANGE_A]));
    const { router } = render("/invoicing");

    await screen.findByRole("table", { name: "Rangos CAI de la institución" }, TIMEOUT);
    expect(router.state.location.pathname).toBe("/invoicing/cai-ranges");
  });

  it("shows the loading state with the shape of the table before any row arrives", async () => {
    route("get", RANGES, caiRangePage([RANGE_A]));
    render("/invoicing/cai-ranges");

    expect(await screen.findByRole("table", { name: "Rangos CAI de la institución" }, TIMEOUT)).toHaveAttribute("aria-busy", "true");
  });

  it("shows the empty state with the way forward for whoever may register", async () => {
    await openList([]);

    expect(screen.getByText("Todavía no hay rangos CAI")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Registrar el primer rango" })).toBeInTheDocument();
  });

  it("shows the empty state of a reader without a way to register, and a way to read the list again", async () => {
    await openList([], "/invoicing/cai-ranges", without("invoicing:configure"));

    expect(screen.getByText("Todavía no hay rangos CAI")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Registrar el primer rango" })).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Actualizar la lista" })).toBeInTheDocument();
  });

  it("shows no matches, not the empty state, when the status leaves nothing, and clears it", async () => {
    const user = userEvent.setup();
    await openList([], "/invoicing/cai-ranges?status=exhausted");

    expect(screen.getByText("Ningún registro coincide con los filtros")).toBeInTheDocument();
    route("get", RANGES, caiRangePage([RANGE_A]));
    await user.click(screen.getByRole("button", { name: "Quitar filtros" }));

    await waitFor(() => {
      expect(lastQuery().has("status")).toBe(false);
    });
    expect(await screen.findByRole("row", { name: /AAAA11-BBBB22/ })).toBeInTheDocument();
  });

  it("shows the error state with a message that can be acted on, and loads the list on retry", async () => {
    const user = userEvent.setup();
    route("get", RANGES, problem("internal-error", 500, { traceId: "trace-9" }), caiRangePage([RANGE_A]));
    render("/invoicing/cai-ranges");

    expect(await screen.findByText("No se pudo cargar la lista de rangos CAI", undefined, TIMEOUT)).toBeInTheDocument();
    expect(screen.getByText(/Identificador para soporte: trace-9/)).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Reintentar" }));

    expect(await screen.findByRole("row", { name: /AAAA11-BBBB22/ })).toBeInTheDocument();
  });
});

describe("the way to register a CAI range", () => {
  it("is a link styled as the button, to the registration screen, for whoever holds invoicing:configure", async () => {
    await openList();

    expect(screen.getByRole("link", { name: "Registrar rango" })).toHaveAttribute("href", "/invoicing/cai-ranges/new");
    expect(screen.queryByRole("button", { name: "Registrar rango" })).not.toBeInTheDocument();
  });

  it("is not drawn without invoicing:configure", async () => {
    await openList([RANGE_A], "/invoicing/cai-ranges", without("invoicing:configure"));

    expect(screen.queryByRole("link", { name: "Registrar rango" })).not.toBeInTheDocument();
  });

  it("opens the registration screen, not a dialog or a panel, and the list is no longer the page", async () => {
    const user = userEvent.setup();
    const { router } = await openList([]);

    await user.click(screen.getByRole("link", { name: "Registrar rango" }));

    await waitFor(() => {
      expect(router.state.location.pathname).toBe("/invoicing/cai-ranges/new");
    });
    expect(await screen.findByRole("heading", { level: 2, name: "Registrar un rango CAI" })).toBeInTheDocument();
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(screen.queryByRole("table")).not.toBeInTheDocument();
  });

  it("carries the filter of the list to the registration screen, so that going back keeps it", async () => {
    const user = userEvent.setup();
    const { router } = await openList([RANGE_A], "/invoicing/cai-ranges?status=active&sort=createdAt:desc");

    await user.click(screen.getByRole("link", { name: "Registrar rango" }));

    await waitFor(() => {
      expect(router.state.location.pathname).toBe("/invoicing/cai-ranges/new");
    });
    expect(router.state.location.searchStr).toContain("status=active");
  });

  it("opens the same screen from the action of the empty state, for whoever may register", async () => {
    const user = userEvent.setup();
    const { router } = await openList([]);

    await user.click(screen.getByRole("button", { name: "Registrar el primer rango" }));

    await waitFor(() => {
      expect(router.state.location.pathname).toBe("/invoicing/cai-ranges/new");
    });
  });
});
