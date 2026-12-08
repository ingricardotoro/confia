import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";
import { adjustmentPage, adjustmentRecord, adjustmentRequest, problem } from "../../test/contract-responses.ts";
import { installMswServer, requests, route } from "../../test/msw-server.ts";
import { renderCharges } from "../../test/render-charges.tsx";
import { statementKeys, studentChargeKeys } from "./charges-keys.ts";

// The inbox and the detail of the adjustment requests over the real routes, the real query layer and the real transport: the page the server serves
// (paged, filtered and ordered there, with all of it in the address), the states of the load, who is offered the decision (the permission `ledger:approve`,
// and not the requester), and the approval and the rejection with their Idempotency-Key and the refusals of the server told in the dialog.
installMswServer();

const BASE = "/api/v1/charges/adjustment-requests";
const ME = "00000000-0000-4000-8000-0000000000a1";
const OTHER = "00000000-0000-4000-8000-0000000000a2";
const TIMEOUT = { timeout: 10_000 };
const MINE = adjustmentRequest({ id: "00000000-0000-4000-8000-0000000f0001", studentCode: "EST-0001", requestedBy: ME });
const THEIRS = adjustmentRequest({ id: "00000000-0000-4000-8000-0000000f0002", studentCode: "EST-0002", requestedBy: OTHER, conceptName: "Colegiatura", amount: { amount: "230.00", currency: "HNL" } });
const REASON = "El cobro estaba bien y no corresponde ajustarlo";
const DECISION = { kind: "APPROVED", decidedAt: "2026-11-02T15:00:00Z", decidedBy: ME, ledgerTransactionId: "00000000-0000-4000-8000-0000000c0001" } as const;

const lists = () => requests().filter((sent) => sent.method === "GET" && sent.path === BASE);
const lastQuery = () => new URLSearchParams(lists().at(-1)?.search ?? "");
const posts = (suffix: string) => requests().filter((sent) => sent.method === "POST" && sent.path.endsWith(suffix));

async function openList(path = "/charges/adjustments", rows: unknown[] = [MINE, THEIRS]) {
  route("get", BASE, adjustmentPage(rows));
  const rendered = renderCharges(path, { accountId: ME });
  const table = await screen.findByRole("table", { name: "Solicitudes de ajuste" }, TIMEOUT);
  await waitFor(() => {
    expect(table).not.toHaveAttribute("aria-busy");
  }, TIMEOUT);
  return rendered;
}

async function openDetail(row: ReturnType<typeof adjustmentRequest>, options: { permissions?: readonly string[]; accountId?: string } = {}) {
  route("get", `${BASE}/${row.id}`, adjustmentRecord(row));
  const rendered = renderCharges(`/charges/adjustments/${row.id}`, { accountId: options.accountId ?? ME, ...(options.permissions === undefined ? {} : { permissions: options.permissions }) });
  await screen.findByRole("heading", { level: 2, name: /Solicitud de/ }, TIMEOUT);
  return rendered;
}

describe("the inbox of adjustment requests", () => {
  it("shows each request with its state and the amount the server holds, and reads the first page with the default order", async () => {
    await openList();

    const row = within(screen.getByRole("row", { name: /EST-0002/ }));
    expect(row.getByText("Colegiatura")).toBeInTheDocument();
    expect(row.getByText("230.00 lempiras hondureños")).toBeInTheDocument();
    expect(row.getByText("Pendiente de aprobación")).toBeInTheDocument();
    expect(lastQuery().get("page")).toBe("0");
    expect(lastQuery().get("size")).toBe("25");
    expect(lastQuery().has("status")).toBe(false);
  });

  it("filters by status on the server and keeps the filter in the address", async () => {
    const user = userEvent.setup();
    const { router } = await openList();

    await user.selectOptions(screen.getByRole("combobox", { name: "Estado" }), "Vencida");

    await waitFor(() => {
      expect(lastQuery().get("status")).toBe("EXPIRED");
    }, TIMEOUT);
    expect(router.state.location.searchStr).toContain("EXPIRED");
  });

  it("reads the status, the order and the page from the address", async () => {
    await openList("/charges/adjustments?status=PENDING&sort=amount:desc&page=2");

    expect(lastQuery().get("status")).toBe("PENDING");
    expect(lastQuery().get("sort")).toBe("amount,desc");
    expect(lastQuery().get("page")).toBe("1");
  });

  it("drops an order the server does not take, such as the one of the manual charges", async () => {
    await openList("/charges/adjustments?sort=total:desc");

    expect(lastQuery().has("sort")).toBe(false);
  });

  it("shows the empty state with its way forward when there are no requests", async () => {
    route("get", BASE, adjustmentPage([]));
    renderCharges("/charges/adjustments", { accountId: ME });

    expect(await screen.findByText("No hay solicitudes de ajuste", {}, TIMEOUT)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Ir a los cargos del estudiante" })).toBeInTheDocument();
  });

  it("shows the error state with the trace id, and Retry loads the list", async () => {
    const user = userEvent.setup();
    route("get", BASE, problem("internal-error", 500, { traceId: "01J8Z4K2QF9P0X" }), adjustmentPage([MINE]));
    renderCharges("/charges/adjustments", { accountId: ME });

    expect(await screen.findByText("No se pudieron cargar las solicitudes", {}, { timeout: 20_000 })).toBeInTheDocument();
    expect(screen.getByText(/Identificador para soporte: 01J8Z4K2QF9P0X/)).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Reintentar" }));

    expect(await screen.findByRole("row", { name: /EST-0001/ }, TIMEOUT)).toBeInTheDocument();
  });

  it("opens the detail of a request from its link", async () => {
    const user = userEvent.setup();
    const { router } = await openList();
    route("get", `${BASE}/${THEIRS.id}`, adjustmentRecord(THEIRS));

    await user.click(within(screen.getByRole("row", { name: /EST-0002/ })).getByRole("link"));

    await waitFor(() => {
      expect(router.state.location.pathname).toBe(`/charges/adjustments/${THEIRS.id}`);
    }, TIMEOUT);
  });
});

describe("who is offered the decision of a request", () => {
  it("offers Approve and Reject on a pending request made by another person, to a role with ledger:approve", async () => {
    await openDetail(THEIRS);

    expect(screen.getByRole("button", { name: "Aprobar" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Rechazar" })).toBeInTheDocument();
  });

  it("offers nothing to the requester, and says that another person must decide", async () => {
    await openDetail(MINE);

    expect(screen.queryByRole("button", { name: "Aprobar" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Rechazar" })).not.toBeInTheDocument();
    expect(screen.getByText(/Usted hizo esta solicitud/)).toBeInTheDocument();
    expect(screen.getByText("Usted")).toBeInTheDocument();
  });

  it("offers nothing to an Administrator, who has charges:create and charges:approve but not ledger:approve", async () => {
    await openDetail(THEIRS, { permissions: ["charges:read", "charges:create", "charges:approve"] });

    expect(screen.queryByRole("button", { name: "Aprobar" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Rechazar" })).not.toBeInTheDocument();
  });

  it.each(["APPROVED", "REJECTED", "EXPIRED"] as const)("offers nothing on a %s request", async (status) => {
    await openDetail({ ...THEIRS, status });

    expect(screen.queryByRole("button", { name: "Aprobar" })).not.toBeInTheDocument();
  });

  it("says the request does not exist when the server answers 404", async () => {
    route("get", `${BASE}/${THEIRS.id}`, problem("resource-not-found", 404));
    renderCharges(`/charges/adjustments/${THEIRS.id}`, { accountId: ME });

    expect(await screen.findByText("No encontramos esta solicitud", {}, TIMEOUT)).toBeInTheDocument();
  });

  it("says the person has no permission when the server answers 403", async () => {
    route("get", `${BASE}/${THEIRS.id}`, problem("forbidden", 403));
    renderCharges(`/charges/adjustments/${THEIRS.id}`, { accountId: ME });

    expect(await screen.findByText("No tiene permiso para ver esta solicitud", {}, TIMEOUT)).toBeInTheDocument();
  });

  it("shows the error with a retry when the load fails", async () => {
    const user = userEvent.setup();
    route("get", `${BASE}/${THEIRS.id}`, problem("internal-error", 500, { traceId: "01J8Z4K2QF9P0X" }), adjustmentRecord(THEIRS));
    renderCharges(`/charges/adjustments/${THEIRS.id}`, { accountId: ME });

    expect(await screen.findByText("No se pudo cargar la solicitud", {}, { timeout: 20_000 })).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Reintentar" }));

    expect(await screen.findByRole("heading", { level: 2, name: /Solicitud de ajuste de/ }, TIMEOUT)).toBeInTheDocument();
  });
});

describe("the approval of a request", () => {
  it("asks for an explicit confirmation, sends the Idempotency-Key once, and reads the request again showing it approved", async () => {
    const user = userEvent.setup();
    await openDetail(THEIRS);
    const approved = adjustmentRecord({ ...THEIRS, status: "APPROVED", decision: DECISION });
    route("post", `${BASE}/${THEIRS.id}/approve`, approved);
    route("get", `${BASE}/${THEIRS.id}`, approved);

    await user.click(screen.getByRole("button", { name: "Aprobar" }));
    const dialog = await screen.findByRole("dialog", { name: "Aprobar ajuste" }, TIMEOUT);
    expect(posts("/approve")).toHaveLength(0);
    await user.click(within(dialog).getByRole("button", { name: "Aprobar ajuste" }));

    expect(await screen.findByText(/Se aprobó el ajuste/, {}, TIMEOUT)).toBeInTheDocument();
    expect(posts("/approve")).toHaveLength(1);
    expect(posts("/approve")[0]?.headers.get("Idempotency-Key")).toMatch(/^[0-9a-f-]{36}$/);
    await waitFor(() => {
      expect(screen.queryByRole("button", { name: "Aprobar" })).not.toBeInTheDocument();
    }, TIMEOUT);
  });

  it("reads again everything the ledger derives, the requests, every list of charges and every statement, once the server confirmed", async () => {
    const user = userEvent.setup();
    const { queryClient } = await openDetail(THEIRS);
    // What other screens read earlier: a list of charges of a student and the statement of that student, as they were cached.
    queryClient.setQueryData(studentChargeKeys.list("sid", {}), "charges");
    queryClient.setQueryData(statementKeys.detail("sid", {}), "statement");
    const invalidated = (key: readonly unknown[]) => queryClient.getQueryState(key)?.isInvalidated === true;
    const approved = adjustmentRecord({ ...THEIRS, status: "APPROVED", decision: DECISION });
    route("post", `${BASE}/${THEIRS.id}/approve`, approved);
    route("get", `${BASE}/${THEIRS.id}`, approved);

    await user.click(screen.getByRole("button", { name: "Aprobar" }));
    const dialog = await screen.findByRole("dialog", { name: "Aprobar ajuste" }, TIMEOUT);
    expect(invalidated(studentChargeKeys.list("sid", {}))).toBe(false);
    await user.click(within(dialog).getByRole("button", { name: "Aprobar ajuste" }));

    await waitFor(() => {
      expect(invalidated(studentChargeKeys.list("sid", {}))).toBe(true);
    }, TIMEOUT);
    expect(invalidated(statementKeys.detail("sid", {}))).toBe(true);
  });

  it("does not read the charges or the statements again after a rejection, which moves no money", async () => {
    const user = userEvent.setup();
    const { queryClient } = await openDetail(THEIRS);
    queryClient.setQueryData(studentChargeKeys.list("sid", {}), "charges");
    queryClient.setQueryData(statementKeys.detail("sid", {}), "statement");
    route("post", `${BASE}/${THEIRS.id}/reject`, adjustmentRecord({ ...THEIRS, status: "REJECTED" }));

    await user.click(screen.getByRole("button", { name: "Rechazar" }));
    const dialog = await screen.findByRole("dialog", { name: "Rechazar ajuste" }, TIMEOUT);
    await user.click(within(dialog).getByRole("textbox", { name: /Motivo del rechazo/ }));
    await user.paste(REASON);
    await user.click(within(dialog).getByRole("button", { name: "Rechazar solicitud" }));

    expect(await screen.findByText(/Se rechazó la solicitud/, {}, TIMEOUT)).toBeInTheDocument();
    expect(queryClient.getQueryState(studentChargeKeys.list("sid", {}))?.isInvalidated).toBe(false);
    expect(queryClient.getQueryState(statementKeys.detail("sid", {}))?.isInvalidated).toBe(false);
  });

  it("tells a self approval refused by the server, in the dialog, with its own text", async () => {
    const user = userEvent.setup();
    // A session that does not say who the person is: the interface offers the action and the server refuses.
    route("get", `${BASE}/${MINE.id}`, adjustmentRecord(MINE));
    renderCharges(`/charges/adjustments/${MINE.id}`);
    await screen.findByRole("heading", { level: 2, name: /Solicitud de/ }, TIMEOUT);
    route("post", `${BASE}/${MINE.id}/approve`, problem("self-approval-forbidden", 403, { traceId: "01J8Z4K2QF9P0X" }));

    await user.click(screen.getByRole("button", { name: "Aprobar" }));
    const dialog = await screen.findByRole("dialog", { name: "Aprobar ajuste" }, TIMEOUT);
    await user.click(within(dialog).getByRole("button", { name: "Aprobar ajuste" }));

    expect(await within(dialog).findByText(/Quien solicitó el ajuste no puede aprobarlo ni rechazarlo/, {}, TIMEOUT)).toBeInTheDocument();
    expect(within(dialog).getByText(/Identificador para soporte: 01J8Z4K2QF9P0X/)).toBeInTheDocument();
  });

  it.each([
    ["approval-expired", /venció sin que nadie la decidiera/],
    ["adjustment-already-decided", /ya había sido aprobada o rechazada/],
    ["adjustment-exceeds-balance", /es mayor que lo que aún se debe del cargo/],
    ["charge-not-adjustable", /está anulado y no debe nada/],
    ["posting-accounts-incomplete", /cuentas/i],
  ] as const)("tells a %s refusal (409) in the dialog", async (code, text) => {
    const user = userEvent.setup();
    await openDetail(THEIRS);
    route("post", `${BASE}/${THEIRS.id}/approve`, problem(code, 409));

    await user.click(screen.getByRole("button", { name: "Aprobar" }));
    const dialog = await screen.findByRole("dialog", { name: "Aprobar ajuste" }, TIMEOUT);
    await user.click(within(dialog).getByRole("button", { name: "Aprobar ajuste" }));

    expect(await within(dialog).findByText(text, {}, TIMEOUT)).toBeInTheDocument();
  });

  it("reads the request again when the server says it is no longer what the screen showed", async () => {
    const user = userEvent.setup();
    await openDetail(THEIRS);
    route("post", `${BASE}/${THEIRS.id}/approve`, problem("adjustment-already-decided", 409));
    const readsOfTheRequest = () => requests().filter((sent) => sent.method === "GET" && sent.path === `${BASE}/${THEIRS.id}`).length;
    const before = readsOfTheRequest();

    await user.click(screen.getByRole("button", { name: "Aprobar" }));
    const dialog = await screen.findByRole("dialog", { name: "Aprobar ajuste" }, TIMEOUT);
    await user.click(within(dialog).getByRole("button", { name: "Aprobar ajuste" }));

    await waitFor(() => {
      expect(readsOfTheRequest()).toBeGreaterThan(before);
    }, TIMEOUT);
  });

  it("sends the same Idempotency-Key again when the answer never arrived", async () => {
    const user = userEvent.setup();
    await openDetail(THEIRS);
    route("post", `${BASE}/${THEIRS.id}/approve`, "network-error", "network-error");

    await user.click(screen.getByRole("button", { name: "Aprobar" }));
    const dialog = await screen.findByRole("dialog", { name: "Aprobar ajuste" }, TIMEOUT);
    await user.click(within(dialog).getByRole("button", { name: "Aprobar ajuste" }));
    await waitFor(() => {
      expect(posts("/approve")).toHaveLength(1);
    }, TIMEOUT);
    await user.click(await within(dialog).findByRole("button", { name: "Aprobar ajuste" }, TIMEOUT));
    await waitFor(() => {
      expect(posts("/approve")).toHaveLength(2);
    }, TIMEOUT);

    expect(posts("/approve")[1]?.headers.get("Idempotency-Key")).toBe(posts("/approve")[0]?.headers.get("Idempotency-Key"));
  });
});

describe("the rejection of a request", () => {
  it("asks for a reason, refuses a short one without sending, and sends the reason with the Idempotency-Key", async () => {
    const user = userEvent.setup();
    await openDetail(THEIRS);
    route("post", `${BASE}/${THEIRS.id}/reject`, adjustmentRecord({ ...THEIRS, status: "REJECTED" }));

    await user.click(screen.getByRole("button", { name: "Rechazar" }));
    const dialog = await screen.findByRole("dialog", { name: "Rechazar ajuste" }, TIMEOUT);
    await user.click(within(dialog).getByRole("textbox", { name: /Motivo del rechazo/ }));
    await user.paste("corto");
    await user.click(within(dialog).getByRole("button", { name: "Rechazar solicitud" }));
    expect((await within(dialog).findAllByText("Escriba de 20 a 500 caracteres.", {}, TIMEOUT)).length).toBeGreaterThan(0);
    expect(posts("/reject")).toHaveLength(0);

    await user.clear(within(dialog).getByRole("textbox", { name: /Motivo del rechazo/ }));
    await user.click(within(dialog).getByRole("textbox", { name: /Motivo del rechazo/ }));
    await user.paste(REASON);
    await user.click(within(dialog).getByRole("button", { name: "Rechazar solicitud" }));

    expect(await screen.findByText(/Se rechazó la solicitud/, {}, TIMEOUT)).toBeInTheDocument();
    expect(posts("/reject")).toHaveLength(1);
    expect(JSON.parse(posts("/reject")[0]?.body ?? "{}")).toEqual({ reason: REASON });
    expect(posts("/reject")[0]?.headers.get("Idempotency-Key")).toMatch(/^[0-9a-f-]{36}$/);
  });

  it("tells a self rejection refused by the server, in the dialog", async () => {
    const user = userEvent.setup();
    route("get", `${BASE}/${MINE.id}`, adjustmentRecord(MINE));
    renderCharges(`/charges/adjustments/${MINE.id}`);
    await screen.findByRole("heading", { level: 2, name: /Solicitud de/ }, TIMEOUT);
    route("post", `${BASE}/${MINE.id}/reject`, problem("self-approval-forbidden", 403));

    await user.click(screen.getByRole("button", { name: "Rechazar" }));
    const dialog = await screen.findByRole("dialog", { name: "Rechazar ajuste" }, TIMEOUT);
    await user.click(within(dialog).getByRole("textbox", { name: /Motivo del rechazo/ }));
    await user.paste(REASON);
    await user.click(within(dialog).getByRole("button", { name: "Rechazar solicitud" }));

    expect(await within(dialog).findByText(/Quien solicitó el ajuste no puede aprobarlo ni rechazarlo/, {}, TIMEOUT)).toBeInTheDocument();
  });
});
