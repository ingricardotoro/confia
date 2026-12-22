import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";
import { requiredPermissionFor } from "../../shared/permissions/route-permissions.ts";
import { caiRange, caiRangePage, caiRangeRecord, problem } from "../../test/contract-responses.ts";
import { installMswServer, requests, route } from "../../test/msw-server.ts";
import { renderFeature } from "../../test/render-feature.tsx";
import { invoicingFeature } from "./feature.tsx";

// The registration of a CAI range as a screen of its own, over the real route, the real query layer and the real transport: the address that
// holds it and the permission behind it, the form with its eight fields, its rules and notes, the way back to the list with the filter it had, and
// the answers of the server (the new range opens, an overlap, a refusal). The ranges here are fictitious.
installMswServer();

const RANGES = "/api/v1/invoicing/cai-ranges";
const NEW_PATH = "/invoicing/cai-ranges/new";
const TIMEOUT = { timeout: 10_000 };
const CREATED_ID = "00000000-0000-4000-8000-0000000c0777";
const NEW_RANGE = { cai: "EEEE55-FFFF66", documentType: "receipt", establishmentCode: "010", emissionPointCode: "020", rangeFrom: 5, rangeTo: 5, authorizedOn: "2026-11-01", issuanceDeadline: "2027-05-01" } as const;

const posts = () => requests().filter((sent) => sent.method === "POST" && sent.path === RANGES);
const bodyOf = (sent: { body: string } | undefined): unknown => JSON.parse(sent?.body ?? "{}");

async function openPage(path = NEW_PATH) {
  route("get", RANGES, caiRangePage([]));
  const rendered = renderFeature(invoicingFeature, path);
  await screen.findByRole("heading", { level: 2, name: "Registrar un rango CAI" }, TIMEOUT);
  return rendered;
}

async function fill(user: ReturnType<typeof userEvent.setup>, override: Record<string, string> = {}) {
  const values = { cai: "EEEE55-FFFF66", establishment: "010", point: "020", from: "5", to: "5", authorized: "2026-11-01", deadline: "2027-05-01", ...override };
  await user.type(screen.getByLabelText(/^CAI/), values.cai);
  await user.selectOptions(screen.getByLabelText(/^Tipo de documento/), "receipt");
  await user.type(screen.getByLabelText(/^Código del establecimiento/), values.establishment);
  await user.type(screen.getByLabelText(/^Código del punto de emisión/), values.point);
  await user.type(screen.getByLabelText(/^Primer número autorizado/), values.from);
  await user.type(screen.getByLabelText(/^Último número autorizado/), values.to);
  await user.type(screen.getByLabelText(/^Fecha de autorización/), values.authorized);
  await user.type(screen.getByLabelText(/^Fecha límite de emisión/), values.deadline);
}

describe("the address of the registration", () => {
  it("needs invoicing:configure, while the rest of the area needs invoicing:read", () => {
    const guards = invoicingFeature.routePermissions ?? [];

    expect(requiredPermissionFor("/invoicing/cai-ranges/new", guards)).toBe("invoicing:configure");
    expect(requiredPermissionFor("/invoicing/cai-ranges", guards)).toBe("invoicing:read");
    expect(requiredPermissionFor(`/invoicing/cai-ranges/${CREATED_ID}`, guards)).toBe("invoicing:read");
  });

  it("is a page of the area, not the detail of a range called «new»", async () => {
    await openPage();

    expect(screen.getByRole("heading", { level: 1, name: "Facturación" })).toBeInTheDocument();
    expect(screen.getAllByRole("heading", { level: 1 })).toHaveLength(1);
    expect(requests().some((sent) => sent.path === `${RANGES}/new`)).toBe(false);
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });
});

describe("the registration screen", () => {
  it("shows the eight labelled fields with their information buttons, the note on the formats and the two actions, laid out for a page", async () => {
    await openPage();

    for (const label of [/^CAI/, /^Tipo de documento/, /^Código del establecimiento/, /^Código del punto de emisión/, /^Primer número autorizado/, /^Último número autorizado/, /^Fecha de autorización/, /^Fecha límite de emisión/]) {
      expect(screen.getByLabelText(label)).toBeRequired();
    }
    expect(screen.getAllByRole("button", { name: /^Más información sobre / })).toHaveLength(8);
    expect(screen.getByText(/Los formatos de estos datos son provisionales/)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Registrar" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Cancelar" })).toBeInTheDocument();
    expect(screen.getByLabelText(/^CAI/).closest("form")).toBeInTheDocument();
    expect(screen.getByLabelText(/^CAI/).closest(".md\\:grid-cols-2")).not.toBeNull();
  });

  it("offers a link back to the list", async () => {
    await openPage();

    expect(screen.getByRole("link", { name: "Volver a los rangos CAI" })).toHaveAttribute("href", "/invoicing/cai-ranges");
  });

  it("returns to the list with its filter, order and page from Cancelar and from the link back, sending nothing", async () => {
    const user = userEvent.setup();
    const { router } = await openPage(`${NEW_PATH}?status=pending&sort=createdAt:desc&page=2`);
    const back = screen.getByRole("link", { name: "Volver a los rangos CAI" });
    expect(back.getAttribute("href")).toContain("/invoicing/cai-ranges?");
    expect(decodeURIComponent(back.getAttribute("href") ?? "")).toContain("status=pending");

    await user.click(screen.getByRole("button", { name: "Cancelar" }));

    await waitFor(() => {
      expect(router.state.location.pathname).toBe("/invoicing/cai-ranges");
    });
    expect(decodeURIComponent(router.state.location.searchStr)).toContain("status=pending");
    expect(decodeURIComponent(router.state.location.searchStr)).toContain("sort=createdAt:desc");
    expect(router.state.location.searchStr).toContain("page=2");
    expect(await screen.findByRole("table", { name: "Rangos CAI de la institución" }, TIMEOUT)).toBeInTheDocument();

    expect(posts()).toHaveLength(0);
  });

  it("returns to the list from the link back", async () => {
    const user = userEvent.setup();
    const { router } = await openPage(`${NEW_PATH}?status=expired`);

    await user.click(screen.getByRole("link", { name: "Volver a los rangos CAI" }));

    await waitFor(() => {
      expect(router.state.location.pathname).toBe("/invoicing/cai-ranges");
    });
    expect(router.state.location.searchStr).toContain("status=expired");
  });

  it("opens the detail of the new range when the server confirms, with the body as typed and no Idempotency-Key, and says it was registered", async () => {
    const user = userEvent.setup();
    const { router } = await openPage();
    const created = caiRange({ ...NEW_RANGE, id: CREATED_ID, currentNumber: 4, status: "pending" });
    route("post", RANGES, caiRangeRecord(created, 201));
    route("get", `${RANGES}/${CREATED_ID}`, caiRangeRecord(created));
    await fill(user);

    await user.click(screen.getByRole("button", { name: "Registrar" }));

    await waitFor(() => {
      expect(router.state.location.pathname).toBe(`/invoicing/cai-ranges/${CREATED_ID}`);
    }, TIMEOUT);
    expect(posts()).toHaveLength(1);
    expect(bodyOf(posts()[0])).toEqual({ ...NEW_RANGE });
    expect(posts()[0]?.headers.has("Idempotency-Key")).toBe(false);
    expect(await screen.findByRole("heading", { level: 2, name: "EEEE55-FFFF66" }, TIMEOUT)).toBeInTheDocument();
    expect(await screen.findByText(/Se registró el rango «EEEE55-FFFF66». Queda pendiente: debe activarlo un Super Administrador distinto de usted./, undefined, TIMEOUT)).toBeInTheDocument();
    // The announcement is for the arrival only: the entry of the history no longer carries it, so a reload does not repeat it.
    await waitFor(() => {
      expect((router.state.location as { state?: Record<string, unknown> }).state?.["caiRangeRegistered"]).toBeUndefined();
    });
  });

  it("refuses an empty form before sending, naming every field", async () => {
    const user = userEvent.setup();
    await openPage();

    await user.click(screen.getByRole("button", { name: "Registrar" }));

    expect(await screen.findByText("Hay 7 campos con errores.")).toBeInTheDocument();
    expect(posts()).toHaveLength(0);
  });

  it("refuses a last number before the first, and a deadline that is not after the authorization, before sending", async () => {
    const user = userEvent.setup();
    await openPage();
    await fill(user, { from: "10", to: "9", authorized: "2026-11-01", deadline: "2026-11-01" });

    await user.click(screen.getByRole("button", { name: "Registrar" }));

    await waitFor(() => {
      expect(screen.getByLabelText(/^Último número autorizado/)).toHaveAccessibleDescription(/El último número no puede ser menor que el primero/);
    });
    expect(screen.getByLabelText(/^Fecha límite de emisión/)).toHaveAccessibleDescription(/debe ser posterior a la fecha de autorización/);
    expect(posts()).toHaveLength(0);
  });

  it("refuses a bound that is not a whole number, and a CAI outside the alphabet, before sending", async () => {
    const user = userEvent.setup();
    await openPage();
    await fill(user, { cai: "AB CD", from: "1.5" });

    await user.click(screen.getByRole("button", { name: "Registrar" }));

    await waitFor(() => {
      expect(screen.getByLabelText(/^Primer número autorizado/)).toHaveAccessibleDescription(/Ingrese un número entero mayor que cero/);
    });
    expect(screen.getByLabelText(/^CAI/)).toBeInvalid();
    expect(posts()).toHaveLength(0);
  });

  it("tells an overlap under the first number, keeps what was typed and stays on the page", async () => {
    const user = userEvent.setup();
    const { router } = await openPage();
    route("post", RANGES, problem("cai-range-overlap", 409));
    await fill(user);

    await user.click(screen.getByRole("button", { name: "Registrar" }));

    await waitFor(() => {
      expect(screen.getByLabelText(/^Primer número autorizado/)).toHaveAccessibleDescription(/se traslapan con los de otro rango/);
    });
    expect(screen.getByLabelText(/^Primer número autorizado/)).toBeInvalid();
    expect(screen.getByLabelText(/^CAI/)).toHaveValue("EEEE55-FFFF66");
    expect(router.state.location.pathname).toBe(NEW_PATH);
  });

  it("tells the field errors of a 400 in the summary", async () => {
    const user = userEvent.setup();
    await openPage();
    route("post", RANGES, problem("validation-failed", 400, { errors: [{ field: "cai", reason: "pattern" }] }));
    await fill(user);

    await user.click(screen.getByRole("button", { name: "Registrar" }));

    await waitFor(() => {
      expect(screen.getByLabelText(/^CAI/)).toHaveAccessibleDescription(/Este dato no es válido/);
    });
  });

  it("tells a 403 as no permission, in the page", async () => {
    const user = userEvent.setup();
    await openPage();
    route("post", RANGES, problem("forbidden", 403));
    await fill(user);

    await user.click(screen.getByRole("button", { name: "Registrar" }));

    expect(await within(screen.getByRole("region", { name: "Registrar un rango CAI" })).findByRole("alert")).toHaveTextContent("No tiene permiso para realizar esta acción.");
  });

  it("sends once while the answer is on its way", async () => {
    const user = userEvent.setup();
    await openPage();
    const created = caiRange({ ...NEW_RANGE, id: CREATED_ID });
    route("post", RANGES, caiRangeRecord(created, 201));
    route("get", `${RANGES}/${CREATED_ID}`, caiRangeRecord(created));
    await fill(user);

    await user.dblClick(screen.getByRole("button", { name: "Registrar" }));

    await screen.findByText(/Se registró el rango/, undefined, TIMEOUT);
    expect(posts()).toHaveLength(1);
  });
});
