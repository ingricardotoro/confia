import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";
import { PERMISSION_CODES } from "../../shared/permissions/permission-codes.ts";
import { caiRange, caiRangeConsumption, caiRangePage, caiRangeRecord, problem } from "../../test/contract-responses.ts";
import { installMswServer, requests, route } from "../../test/msw-server.ts";
import { renderFeature } from "../../test/render-feature.tsx";
import { invoicingFeature } from "./feature.tsx";

// The CAI ranges list over the real route, the real query layer and the real transport: the list as the server serves it (status, order and
// page on the server and in the address), what each row shows of the consumption the server computed, the registration side panel behind
// `invoicing:configure`, its refusals, and the states of the load. The ranges here are fictitious.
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
const posts = () => requests().filter((sent) => sent.method === "POST" && sent.path === RANGES);
const bodyOf = (sent: { body: string } | undefined): unknown => JSON.parse(sent?.body ?? "{}");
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

describe("registering a CAI range", () => {
  const NEW_RANGE = { cai: "EEEE55-FFFF66", documentType: "receipt", establishmentCode: "010", emissionPointCode: "020", rangeFrom: 5, rangeTo: 5, authorizedOn: "2026-11-01", issuanceDeadline: "2027-05-01" } as const;

  async function fill(dialog: HTMLElement, user: ReturnType<typeof userEvent.setup>, override: Record<string, string> = {}) {
    const values = { cai: "EEEE55-FFFF66", establishment: "010", point: "020", from: "5", to: "5", authorized: "2026-11-01", deadline: "2027-05-01", ...override };
    await user.type(within(dialog).getByLabelText(/^CAI/), values.cai);
    await user.selectOptions(within(dialog).getByLabelText(/^Tipo de documento/), "receipt");
    await user.type(within(dialog).getByLabelText(/^Código del establecimiento/), values.establishment);
    await user.type(within(dialog).getByLabelText(/^Código del punto de emisión/), values.point);
    await user.type(within(dialog).getByLabelText(/^Primer número autorizado/), values.from);
    await user.type(within(dialog).getByLabelText(/^Último número autorizado/), values.to);
    await user.type(within(dialog).getByLabelText(/^Fecha de autorización/), values.authorized);
    await user.type(within(dialog).getByLabelText(/^Fecha límite de emisión/), values.deadline);
  }

  async function openDialog(user: ReturnType<typeof userEvent.setup>) {
    await user.click(screen.getByRole("button", { name: "Registrar rango" }));
    return screen.findByRole("dialog", { name: "Registrar un rango CAI" });
  }

  it("is offered to whoever holds invoicing:configure", async () => {
    await openList();

    expect(screen.getByRole("button", { name: "Registrar rango" })).toBeInTheDocument();
  });

  it("does not draw the register action without invoicing:configure", async () => {
    await openList([RANGE_A], "/invoicing/cai-ranges", without("invoicing:configure"));

    expect(screen.queryByRole("button", { name: "Registrar rango" })).not.toBeInTheDocument();
  });

  it("opens the registration in a side panel anchored to the right, not in a centred dialog, with the information buttons of its fields", async () => {
    const user = userEvent.setup();
    await openList([]);

    const panel = await openDialog(user);

    expect(panel).toHaveClass("right-0", "inset-y-0");
    expect(panel).not.toHaveClass("left-1/2");
    expect(within(panel).getAllByRole("button", { name: /^Más información sobre / })).toHaveLength(8);
  });

  it("closes the panel with Escape, with Cancelar and with its close button, and returns the focus to the button that opened it", async () => {
    const user = userEvent.setup();
    await openList([]);
    const opener = screen.getByRole("button", { name: "Registrar rango" });

    const first = await openDialog(user);
    await user.keyboard("{Escape}");
    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    });
    expect(opener).toHaveFocus();

    await openDialog(user);
    await user.click(screen.getByRole("button", { name: "Cancelar" }));
    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    });

    await openDialog(user);
    await user.click(screen.getByRole("button", { name: "Cerrar" }));
    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    });
    expect(first).not.toBeInTheDocument();
    expect(posts()).toHaveLength(0);
  });

  it("starts with the focus on the CAI field, not on an information button", async () => {
    const user = userEvent.setup();
    await openList([]);

    const panel = await openDialog(user);

    await waitFor(() => {
      expect(within(panel).getByLabelText(/^CAI/)).toHaveFocus();
    });
  });

  it("registers a range of a single number with the body as typed, no Idempotency-Key, tells it is pending, and lists again", async () => {
    const user = userEvent.setup();
    await openList([]);
    route("post", RANGES, caiRangeRecord(caiRange({ ...NEW_RANGE, currentNumber: 4, status: "pending" }), 201));
    route("get", RANGES, caiRangePage([RANGE_A]));
    const dialog = await openDialog(user);
    await fill(dialog, user);

    await user.click(within(dialog).getByRole("button", { name: "Registrar" }));

    expect(await screen.findByText(/Se registró el rango «EEEE55-FFFF66». Queda pendiente: debe activarlo un Super Administrador distinto de usted./, undefined, TIMEOUT)).toBeInTheDocument();
    expect(posts()).toHaveLength(1);
    expect(bodyOf(posts()[0])).toEqual(NEW_RANGE);
    expect(posts()[0]?.headers.has("Idempotency-Key")).toBe(false);
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(await screen.findByRole("row", { name: /AAAA11-BBBB22/ })).toBeInTheDocument();
  });

  it("refuses an empty form before sending, naming every field", async () => {
    const user = userEvent.setup();
    await openList([]);
    const dialog = await openDialog(user);

    await user.click(within(dialog).getByRole("button", { name: "Registrar" }));

    expect(await within(dialog).findByText("Hay 7 campos con errores.")).toBeInTheDocument();
    expect(posts()).toHaveLength(0);
  });

  it("refuses a last number before the first, and a deadline that is not after the authorization, before sending", async () => {
    const user = userEvent.setup();
    await openList([]);
    const dialog = await openDialog(user);
    await fill(dialog, user, { from: "10", to: "9", authorized: "2026-11-01", deadline: "2026-11-01" });

    await user.click(within(dialog).getByRole("button", { name: "Registrar" }));

    await waitFor(() => {
      expect(within(dialog).getByLabelText(/^Último número autorizado/)).toHaveAccessibleDescription(/El último número no puede ser menor que el primero/);
    });
    expect(within(dialog).getByLabelText(/^Fecha límite de emisión/)).toHaveAccessibleDescription(/debe ser posterior a la fecha de autorización/);
    expect(posts()).toHaveLength(0);
  });

  it("refuses a bound that is not a whole number, and a CAI outside the alphabet, before sending", async () => {
    const user = userEvent.setup();
    await openList([]);
    const dialog = await openDialog(user);
    await fill(dialog, user, { cai: "AB CD", from: "1.5" });

    await user.click(within(dialog).getByRole("button", { name: "Registrar" }));

    await waitFor(() => {
      expect(within(dialog).getByLabelText(/^Primer número autorizado/)).toHaveAccessibleDescription(/Ingrese un número entero mayor que cero/);
    });
    expect(within(dialog).getByLabelText(/^CAI/)).toBeInvalid();
    expect(posts()).toHaveLength(0);
  });

  it("tells an overlap under the first number, keeps what was typed and leaves the dialog open", async () => {
    const user = userEvent.setup();
    await openList([]);
    route("post", RANGES, problem("cai-range-overlap", 409));
    const dialog = await openDialog(user);
    await fill(dialog, user);

    await user.click(within(dialog).getByRole("button", { name: "Registrar" }));

    await waitFor(() => {
      expect(within(dialog).getByLabelText(/^Primer número autorizado/)).toHaveAccessibleDescription(/se traslapan con los de otro rango/);
    });
    expect(within(dialog).getByLabelText(/^Primer número autorizado/)).toBeInvalid();
    expect(within(dialog).getByLabelText(/^CAI/)).toHaveValue("EEEE55-FFFF66");
    expect(screen.getByRole("dialog", { name: "Registrar un rango CAI" })).toBeInTheDocument();
  });

  it("tells the field errors of a 400 in the summary", async () => {
    const user = userEvent.setup();
    await openList([]);
    route("post", RANGES, problem("validation-failed", 400, { errors: [{ field: "cai", reason: "pattern" }] }));
    const dialog = await openDialog(user);
    await fill(dialog, user);

    await user.click(within(dialog).getByRole("button", { name: "Registrar" }));

    await waitFor(() => {
      expect(within(dialog).getByLabelText(/^CAI/)).toHaveAccessibleDescription(/Este dato no es válido/);
    });
  });

  it("tells a 403 as no permission, in the dialog", async () => {
    const user = userEvent.setup();
    await openList([]);
    route("post", RANGES, problem("forbidden", 403));
    const dialog = await openDialog(user);
    await fill(dialog, user);

    await user.click(within(dialog).getByRole("button", { name: "Registrar" }));

    expect(await within(dialog).findByRole("alert")).toHaveTextContent("No tiene permiso para realizar esta acción.");
  });

  it("sends once while the answer is on its way", async () => {
    const user = userEvent.setup();
    await openList([]);
    route("post", RANGES, caiRangeRecord(caiRange(NEW_RANGE), 201));
    const dialog = await openDialog(user);
    await fill(dialog, user);

    await user.dblClick(within(dialog).getByRole("button", { name: "Registrar" }));

    await screen.findByText(/Se registró el rango/, undefined, TIMEOUT);
    expect(posts()).toHaveLength(1);
  });
});
