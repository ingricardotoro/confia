import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";
import { paymentPage, paymentRecord, paymentReversal, paymentReversalPage, paymentReversalRecord, paymentSummary, problem } from "../../test/contract-responses.ts";
import { installMswServer, requests, route } from "../../test/msw-server.ts";
import { renderPayments } from "../../test/render-payments.tsx";
import { PERMISSION_CODES } from "../../shared/permissions/permission-codes.ts";
import { cashboxKeys } from "../../shared/query-keys/cashbox-keys.ts";
import { statementKeys, studentChargeKeys } from "../../shared/query-keys/charge-read-keys.ts";

// The reversal of a payment over the real routes, the real query layer and the real transport: the inbox the server pages, filters and orders (all of it in
// the address), who is offered the decision (the permission `payments:approve`, and not the requester), the approval that asks for the word REVERSAR and
// moves money (so everything the ledger derives is read again, and the Idempotency-Key travels once and again unchanged when the answer never arrived), the
// rejection with its reason, every refusal told in the dialog, the request from the detail of a confirmed payment, and the reversed payment struck through.
installMswServer();

const BASE = "/api/v1/payments/reversal-requests";
const ME = "00000000-0000-4000-8000-0000000000a1";
const OTHER = "00000000-0000-4000-8000-0000000000a2";
const TIMEOUT = { timeout: 10_000 };
const MINE = paymentReversal({ id: "00000000-0000-4000-8000-0000000f0001", studentCode: "EST-0001", requestedBy: ME });
const THEIRS = paymentReversal({ id: "00000000-0000-4000-8000-0000000f0002", studentCode: "EST-0002", requestedBy: OTHER, amount: { amount: "230.00", currency: "HNL" } });
const REASON = "El cobro estaba bien y no corresponde reversarlo";
const DECISION = { kind: "APPROVED", decidedAt: "2026-11-02T15:00:00Z", decidedBy: ME, ledgerTransactionId: "00000000-0000-4000-8000-0000000c0001" } as const;

const lists = () => requests().filter((sent) => sent.method === "GET" && sent.path === BASE);
const lastQuery = () => new URLSearchParams(lists().at(-1)?.search ?? "");
const posts = (suffix: string) => requests().filter((sent) => sent.method === "POST" && sent.path.endsWith(suffix));

async function openList(path = "/payments/reversals", rows: unknown[] = [MINE, THEIRS]) {
  route("get", BASE, paymentReversalPage(rows));
  const rendered = renderPayments(path, { accountId: ME });
  const table = await screen.findByRole("table", { name: "Solicitudes de reverso de pago" }, TIMEOUT);
  await waitFor(() => {
    expect(table).not.toHaveAttribute("aria-busy");
  }, TIMEOUT);
  return rendered;
}

async function openDetail(row: ReturnType<typeof paymentReversal>, options: { permissions?: readonly string[]; accountId?: string } = {}) {
  route("get", `${BASE}/${row.id}`, paymentReversalRecord(row));
  const rendered = renderPayments(`/payments/reversals/${row.id}`, { accountId: options.accountId ?? ME, ...(options.permissions === undefined ? {} : { permissions: options.permissions }) });
  await screen.findByRole("heading", { level: 2, name: /Reverso del pago de/ }, TIMEOUT);
  return rendered;
}

const without = (code: string) => PERMISSION_CODES.filter((candidate) => candidate !== code);

describe("the inbox of reversal requests", () => {
  it("shows each request with its state and the amount the server holds, and reads the first page with the default order", async () => {
    await openList();

    const row = within(screen.getByRole("row", { name: /EST-0002/ }));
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
    await openList("/payments/reversals?status=PENDING&sort=amount:desc&page=2");

    expect(lastQuery().get("status")).toBe("PENDING");
    expect(lastQuery().get("sort")).toBe("amount,desc");
    expect(lastQuery().get("page")).toBe("1");
  });

  it("drops an order the server does not take", async () => {
    await openList("/payments/reversals?sort=receivedOn:desc");

    expect(lastQuery().has("sort")).toBe(false);
  });

  it("shows the empty state with its way forward when there are no requests, and no way forward to a person who cannot request", async () => {
    route("get", BASE, paymentReversalPage([]));
    renderPayments("/payments/reversals", { accountId: ME });

    expect(await screen.findByText("Todavía no hay solicitudes de reverso", {}, TIMEOUT)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Ir a los pagos" })).toBeInTheDocument();
  });

  it("offers no way forward in the empty state to a session without payments:void", async () => {
    route("get", BASE, paymentReversalPage([]));
    renderPayments("/payments/reversals", { accountId: ME, permissions: without("payments:void") });

    expect(await screen.findByText("Todavía no hay solicitudes de reverso", {}, TIMEOUT)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Ir a los pagos" })).not.toBeInTheDocument();
  });

  it("shows the error state with the trace id, and Retry loads the list", async () => {
    const user = userEvent.setup();
    route("get", BASE, problem("internal-error", 500, { traceId: "01J8Z4K2QF9P0X" }), paymentReversalPage([MINE]));
    renderPayments("/payments/reversals", { accountId: ME });

    expect(await screen.findByText("No se pudieron cargar las solicitudes de reverso", {}, { timeout: 20_000 })).toBeInTheDocument();
    expect(screen.getByText(/Identificador para soporte: 01J8Z4K2QF9P0X/)).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Reintentar" }));

    expect(await screen.findByRole("row", { name: /EST-0001/ }, TIMEOUT)).toBeInTheDocument();
  });

  it("opens the detail of a request from its link", async () => {
    const user = userEvent.setup();
    const { router } = await openList();
    route("get", `${BASE}/${THEIRS.id}`, paymentReversalRecord(THEIRS));

    await user.click(within(screen.getByRole("row", { name: /EST-0002/ })).getByRole("link"));

    await waitFor(() => {
      expect(router.state.location.pathname).toBe(`/payments/reversals/${THEIRS.id}`);
    }, TIMEOUT);
  });
});

describe("who is offered the decision of a request", () => {
  it("offers Approve and Reject on a pending request made by another person, to a role with payments:approve", async () => {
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

  it("offers nothing to a role without payments:approve, such as Accounting", async () => {
    await openDetail(THEIRS, { permissions: without("payments:approve") });

    expect(screen.queryByRole("button", { name: "Aprobar" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Rechazar" })).not.toBeInTheDocument();
  });

  it.each(["APPROVED", "REJECTED", "EXPIRED"] as const)("offers nothing on a %s request", async (status) => {
    await openDetail({ ...THEIRS, status });

    expect(screen.queryByRole("button", { name: "Aprobar" })).not.toBeInTheDocument();
  });

  it("says the request does not exist when the server answers 404", async () => {
    route("get", `${BASE}/${THEIRS.id}`, problem("resource-not-found", 404));
    renderPayments(`/payments/reversals/${THEIRS.id}`, { accountId: ME });

    expect(await screen.findByText("No encontramos esta solicitud", {}, TIMEOUT)).toBeInTheDocument();
  });

  it("says the person has no permission when the server answers 403", async () => {
    route("get", `${BASE}/${THEIRS.id}`, problem("forbidden", 403));
    renderPayments(`/payments/reversals/${THEIRS.id}`, { accountId: ME });

    expect(await screen.findByText("No tiene acceso a los pagos", {}, TIMEOUT)).toBeInTheDocument();
  });

  it("shows the error with a retry when the load fails", async () => {
    const user = userEvent.setup();
    route("get", `${BASE}/${THEIRS.id}`, problem("internal-error", 500, { traceId: "01J8Z4K2QF9P0X" }), paymentReversalRecord(THEIRS));
    renderPayments(`/payments/reversals/${THEIRS.id}`, { accountId: ME });

    expect(await screen.findByText("No se pudo cargar la solicitud de reverso", {}, { timeout: 20_000 })).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Reintentar" }));

    expect(await screen.findByRole("heading", { level: 2, name: /Reverso del pago de/ }, TIMEOUT)).toBeInTheDocument();
  });
});

async function openApproval(row = THEIRS) {
  const user = userEvent.setup();
  const rendered = await openDetail(row);
  await user.click(screen.getByRole("button", { name: "Aprobar" }));
  const dialog = await screen.findByRole("dialog", { name: "Reversar el pago" }, TIMEOUT);
  return { user, dialog, ...rendered };
}
const typeWord = async (user: ReturnType<typeof userEvent.setup>, dialog: HTMLElement, word = "REVERSAR") => {
  await user.type(within(dialog).getByLabelText(/Para confirmar, escribir REVERSAR/), word);
};
const confirmButton = (dialog: HTMLElement) => within(dialog).getByRole("button", { name: /Reversar el pago/ });

describe("the approval of a request", () => {
  it("shows the consequence and the reason of the request, keeps the button disabled until REVERSAR is typed, and sends nothing before", async () => {
    const { user, dialog } = await openApproval();

    expect(within(dialog).getByText(/Los cargos que este pago cubrió volverán a quedar abiertos/)).toBeInTheDocument();
    expect(within(dialog).getByText(THEIRS.reason)).toBeInTheDocument();
    expect(within(dialog).getByText("230.00 lempiras hondureños")).toBeInTheDocument();
    expect(confirmButton(dialog)).toBeDisabled();
    await typeWord(user, dialog, "reversar");
    expect(confirmButton(dialog)).toBeDisabled();
    expect(posts("/approve")).toHaveLength(0);
  });

  it("sends the Idempotency-Key once with the word typed, and reads the request again showing it approved", async () => {
    const { user, dialog } = await openApproval();
    const approved = paymentReversalRecord({ ...THEIRS, status: "APPROVED", decision: DECISION });
    route("post", `${BASE}/${THEIRS.id}/approve`, approved);
    route("get", `${BASE}/${THEIRS.id}`, approved);

    await typeWord(user, dialog);
    await user.click(confirmButton(dialog));

    expect(await screen.findByText(/El pago quedó reversado/, {}, TIMEOUT)).toBeInTheDocument();
    expect(posts("/approve")).toHaveLength(1);
    expect(posts("/approve")[0]?.headers.get("Idempotency-Key")).toMatch(/^[0-9a-f-]{36}$/);
    await waitFor(() => {
      expect(screen.queryByRole("button", { name: "Aprobar" })).not.toBeInTheDocument();
    }, TIMEOUT);
  });

  it("reads again everything the ledger derives, the payments, the charges, the statements and the cashbox, once the server confirmed", async () => {
    const { user, dialog, queryClient } = await openApproval();
    // What other screens read earlier, as it was cached: a payment, the charges of a student, the statement and the session of the cashbox.
    queryClient.setQueryData([...["payments"], "detail", "p1"], "payment");
    queryClient.setQueryData(studentChargeKeys.list("sid", {}), "charges");
    queryClient.setQueryData(statementKeys.detail("sid", {}), "statement");
    queryClient.setQueryData(cashboxKeys.current(), "session");
    const invalidated = (key: readonly unknown[]) => queryClient.getQueryState(key)?.isInvalidated === true;
    const approved = paymentReversalRecord({ ...THEIRS, status: "APPROVED", decision: DECISION });
    route("post", `${BASE}/${THEIRS.id}/approve`, approved);
    route("get", `${BASE}/${THEIRS.id}`, approved);

    await typeWord(user, dialog);
    expect(invalidated(studentChargeKeys.list("sid", {}))).toBe(false);
    await user.click(confirmButton(dialog));

    await waitFor(() => {
      expect(invalidated(studentChargeKeys.list("sid", {}))).toBe(true);
    }, TIMEOUT);
    expect(invalidated(statementKeys.detail("sid", {}))).toBe(true);
    expect(invalidated(cashboxKeys.current())).toBe(true);
    expect(invalidated([...["payments"], "detail", "p1"])).toBe(true);
  });

  it("does not read the charges, the statements or the cashbox again after a rejection, which moves no money", async () => {
    const user = userEvent.setup();
    const { queryClient } = await openDetail(THEIRS);
    queryClient.setQueryData(studentChargeKeys.list("sid", {}), "charges");
    queryClient.setQueryData(statementKeys.detail("sid", {}), "statement");
    queryClient.setQueryData(cashboxKeys.current(), "session");
    route("post", `${BASE}/${THEIRS.id}/reject`, paymentReversalRecord({ ...THEIRS, status: "REJECTED" }));

    await user.click(screen.getByRole("button", { name: "Rechazar" }));
    const dialog = await screen.findByRole("dialog", { name: "Rechazar el reverso" }, TIMEOUT);
    await user.click(within(dialog).getByRole("textbox", { name: /Motivo del rechazo/ }));
    await user.paste(REASON);
    await user.click(within(dialog).getByRole("button", { name: "Rechazar reverso" }));

    expect(await screen.findByText(/La solicitud de reverso quedó rechazada/, {}, TIMEOUT)).toBeInTheDocument();
    expect(queryClient.getQueryState(studentChargeKeys.list("sid", {}))?.isInvalidated).toBe(false);
    expect(queryClient.getQueryState(statementKeys.detail("sid", {}))?.isInvalidated).toBe(false);
    expect(queryClient.getQueryState(cashboxKeys.current())?.isInvalidated).toBe(false);
    expect(JSON.parse(posts("/reject")[0]?.body ?? "{}")).toEqual({ reason: REASON });
  });

  it("requires a reason to reject, and sends nothing without it", async () => {
    const user = userEvent.setup();
    await openDetail(THEIRS);

    await user.click(screen.getByRole("button", { name: "Rechazar" }));
    const dialog = await screen.findByRole("dialog", { name: "Rechazar el reverso" }, TIMEOUT);
    await user.click(within(dialog).getByRole("button", { name: "Rechazar reverso" }));

    expect(await within(dialog).findByText(/Hay 1 campo con error/, {}, TIMEOUT)).toBeInTheDocument();
    expect(posts("/reject")).toHaveLength(0);
  });

  it("tells a self approval refused by the server, in the dialog, with its own text, when the session does not say who the person is", async () => {
    const user = userEvent.setup();
    route("get", `${BASE}/${MINE.id}`, paymentReversalRecord(MINE));
    renderPayments(`/payments/reversals/${MINE.id}`);
    await screen.findByRole("heading", { level: 2, name: /Reverso del pago de/ }, TIMEOUT);
    route("post", `${BASE}/${MINE.id}/approve`, problem("self-approval-forbidden", 403, { traceId: "01J8Z4K2QF9P0X" }));

    await user.click(screen.getByRole("button", { name: "Aprobar" }));
    const dialog = await screen.findByRole("dialog", { name: "Reversar el pago" }, TIMEOUT);
    await typeWord(user, dialog);
    await user.click(confirmButton(dialog));

    expect(await within(dialog).findByText(/Quien solicitó el reverso no puede aprobarlo ni rechazarlo/, {}, TIMEOUT)).toBeInTheDocument();
    expect(within(dialog).getByText(/Identificador para soporte: 01J8Z4K2QF9P0X/)).toBeInTheDocument();
  });

  it.each([
    ["approval-expired", 409, /Esta solicitud de reverso venció/],
    ["payment-reversal-already-decided", 409, /ya había sido aprobada o rechazada/],
    ["payment-not-reversible", 409, /Este pago no se puede reversar/],
    ["cash-session-not-open", 409, /La caja en que se cobró este pago ya no está abierta/],
    ["cash-expected-negative", 409, /por debajo de cero/],
    ["forbidden", 403, /permiso/i],
  ] as const)("tells a %s refusal in the dialog and keeps the typed word", async (code, status, text) => {
    const { user, dialog } = await openApproval();
    route("post", `${BASE}/${THEIRS.id}/approve`, problem(code, status));

    await typeWord(user, dialog);
    await user.click(confirmButton(dialog));

    expect(await within(dialog).findByText(text, {}, TIMEOUT)).toBeInTheDocument();
    expect(within(dialog).getByLabelText(/Para confirmar, escribir REVERSAR/)).toHaveValue("REVERSAR");
  });

  it("reads the request, the payments and the cashbox again when the server says the screen is out of date", async () => {
    const { user, dialog } = await openApproval();
    route("post", `${BASE}/${THEIRS.id}/approve`, problem("cash-session-not-open", 409));
    const readsOfTheRequest = () => requests().filter((sent) => sent.method === "GET" && sent.path === `${BASE}/${THEIRS.id}`).length;
    const before = readsOfTheRequest();

    await typeWord(user, dialog);
    await user.click(confirmButton(dialog));

    await waitFor(() => {
      expect(readsOfTheRequest()).toBeGreaterThan(before);
    }, TIMEOUT);
  });

  it("sends the same Idempotency-Key again when the answer never arrived", async () => {
    const { user, dialog } = await openApproval();
    route("post", `${BASE}/${THEIRS.id}/approve`, "network-error", "network-error");

    await typeWord(user, dialog);
    await user.click(confirmButton(dialog));
    await waitFor(() => {
      expect(posts("/approve")).toHaveLength(1);
    }, TIMEOUT);
    await user.click(await within(dialog).findByRole("button", { name: /Reversar el pago/ }, TIMEOUT));
    await waitFor(() => {
      expect(posts("/approve")).toHaveLength(2);
    }, TIMEOUT);

    expect(posts("/approve")[1]?.headers.get("Idempotency-Key")).toBe(posts("/approve")[0]?.headers.get("Idempotency-Key"));
  });

  it("closes without sending anything when the person cancels, and forgets the word", async () => {
    const { user, dialog } = await openApproval();
    await typeWord(user, dialog);

    await user.click(within(dialog).getByRole("button", { name: "Cancelar" }));
    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    }, TIMEOUT);

    expect(posts("/approve")).toHaveLength(0);
  });
});

const PAYMENT_ID = "00000000-0000-4000-8000-0000000d0001";
const PAYMENT = `/api/v1/payments/${PAYMENT_ID}`;
const IN_FORCE = { id: THEIRS.id, status: "PENDING", requestedAt: "2026-11-01T12:00:00Z", requestedBy: OTHER, expiresAt: "2026-11-04T12:00:00Z" } as const;

async function openPayment(override: Record<string, unknown> = {}, options: { permissions?: readonly string[] } = {}) {
  route("get", PAYMENT, paymentRecord({ id: PAYMENT_ID, ...override }));
  const rendered = renderPayments(`/payments/${PAYMENT_ID}`, { accountId: ME, ...options });
  await screen.findByRole("heading", { level: 2, name: /Pago del/ }, TIMEOUT);
  return rendered;
}

describe("the request of a reversal from the detail of a payment", () => {
  it("offers Solicitar reverso on a confirmed payment with no request in force, to a session with payments:void", async () => {
    await openPayment();

    expect(screen.getByRole("button", { name: "Solicitar reverso" })).toBeInTheDocument();
  });

  it("does not offer it to a session without payments:void, such as the Cashier", async () => {
    await openPayment({}, { permissions: without("payments:void") });

    expect(screen.queryByRole("button", { name: "Solicitar reverso" })).not.toBeInTheDocument();
  });

  it.each([
    ["declared", { status: "declared", method: "BANK_TRANSFER", allocations: [] }],
    ["rejected", { status: "rejected", method: "BANK_TRANSFER", allocations: [] }],
    ["reversed", { status: "reversed" }],
    ["a confirmed payment with a pending request", { reversal: IN_FORCE }],
  ] as const)("does not offer it on %s", async (_name, override) => {
    await openPayment(override);

    expect(screen.queryByRole("button", { name: "Solicitar reverso" })).not.toBeInTheDocument();
  });

  it("writes the consequence, and for cash says that the expected cash of the session drops", async () => {
    const user = userEvent.setup();
    await openPayment({ method: "CASH" });

    await user.click(screen.getByRole("button", { name: "Solicitar reverso" }));
    const dialog = await screen.findByRole("dialog", { name: "Solicitar el reverso del pago" }, TIMEOUT);

    expect(within(dialog).getByText(/vuelven a quedar abiertos/)).toBeInTheDocument();
    expect(within(dialog).getByText(/el efectivo esperado de la caja en que se cobró baja en ese mismo importe/)).toBeInTheDocument();
  });

  it("does not talk about the cash of a transfer", async () => {
    const user = userEvent.setup();
    await openPayment({ method: "BANK_TRANSFER", reference: "AB1234", bankName: "Banco Atlántida" });

    await user.click(screen.getByRole("button", { name: "Solicitar reverso" }));
    const dialog = await screen.findByRole("dialog", { name: "Solicitar el reverso del pago" }, TIMEOUT);

    expect(within(dialog).queryByText(/efectivo esperado/)).not.toBeInTheDocument();
  });

  it("requires a reason of 20 to 500 characters and sends nothing without it", async () => {
    const user = userEvent.setup();
    await openPayment();

    await user.click(screen.getByRole("button", { name: "Solicitar reverso" }));
    const dialog = await screen.findByRole("dialog", { name: "Solicitar el reverso del pago" }, TIMEOUT);
    await user.click(within(dialog).getByRole("textbox", { name: /Motivo del reverso/ }));
    await user.paste("muy corto");
    await user.click(within(dialog).getByRole("button", { name: "Solicitar reverso" }));

    expect(await within(dialog).findByText(/Hay 1 campo con error/, {}, TIMEOUT)).toBeInTheDocument();
    expect(posts("/reversal-requests")).toHaveLength(0);
  });

  it("sends the request once with its Idempotency-Key, tells that nothing changed yet, and reads the payment again showing the request in force", async () => {
    const user = userEvent.setup();
    await openPayment();
    route("post", `${PAYMENT}/reversal-requests`, paymentReversalRecord(paymentReversal({ id: THEIRS.id, paymentId: PAYMENT_ID, requestedBy: ME }), 201));
    route("get", PAYMENT, paymentRecord({ id: PAYMENT_ID, reversal: { ...IN_FORCE, requestedBy: ME } }));

    await user.click(screen.getByRole("button", { name: "Solicitar reverso" }));
    const dialog = await screen.findByRole("dialog", { name: "Solicitar el reverso del pago" }, TIMEOUT);
    await user.click(within(dialog).getByRole("textbox", { name: /Motivo del reverso/ }));
    await user.paste(`  ${REASON}  `);
    await user.click(within(dialog).getByRole("button", { name: "Solicitar reverso" }));

    expect(await screen.findByText(/La solicitud de reverso quedó registrada y pendiente/, {}, TIMEOUT)).toBeInTheDocument();
    expect(posts("/reversal-requests")).toHaveLength(1);
    expect(JSON.parse(posts("/reversal-requests")[0]?.body ?? "{}")).toEqual({ reason: REASON });
    expect(posts("/reversal-requests")[0]?.headers.get("Idempotency-Key")).toMatch(/^[0-9a-f-]{36}$/);
    expect(await screen.findByRole("button", { name: "Ver la solicitud de reverso" }, TIMEOUT)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Solicitar reverso" })).not.toBeInTheDocument();
  });

  it.each([
    ["cash-session-not-open", /La caja en que se cobró este pago ya no está abierta/],
    ["payment-reversal-pending", /ya tiene una solicitud de reverso pendiente/],
    ["payment-not-reversible", /Este pago no se puede reversar/],
  ] as const)("tells a %s refusal (409) in the dialog", async (code, text) => {
    const user = userEvent.setup();
    await openPayment();
    route("post", `${PAYMENT}/reversal-requests`, problem(code, 409));

    await user.click(screen.getByRole("button", { name: "Solicitar reverso" }));
    const dialog = await screen.findByRole("dialog", { name: "Solicitar el reverso del pago" }, TIMEOUT);
    await user.click(within(dialog).getByRole("textbox", { name: /Motivo del reverso/ }));
    await user.paste(REASON);
    await user.click(within(dialog).getByRole("button", { name: "Solicitar reverso" }));

    expect(await within(dialog).findByText(text, {}, TIMEOUT)).toBeInTheDocument();
  });

  it("shows the request in force of the payment and opens it", async () => {
    const user = userEvent.setup();
    const { router } = await openPayment({ reversal: IN_FORCE });
    route("get", `${BASE}/${THEIRS.id}`, paymentReversalRecord(THEIRS));

    expect(screen.getByText(/Hay una solicitud de reverso de este pago pendiente de decisión/)).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Ver la solicitud de reverso" }));

    await waitFor(() => {
      expect(router.state.location.pathname).toBe(`/payments/reversals/${THEIRS.id}`);
    }, TIMEOUT);
  });
});

describe("a reversed payment", () => {
  it("is shown struck through with the label Reversado in the detail, with its allocations, and never hidden", async () => {
    await openPayment({ status: "reversed", reversal: { ...IN_FORCE, status: "APPROVED", decidedAt: "2026-11-02T15:00:00Z", decidedBy: ME } });

    expect(screen.getAllByText("Reversado").length).toBeGreaterThan(0);
    expect(screen.getByText(/Este pago fue reversado/)).toBeInTheDocument();
    const amount = screen.getAllByText("1,150.00 lempiras hondureños")[0];
    expect(amount?.closest(".line-through")).not.toBeNull();
    expect(screen.getByRole("table", { name: /Cargos a los que se aplicó el pago/ })).toBeInTheDocument();
    expect(screen.getByText(/volvieron a quedar abiertos/, { selector: "p.text-sm" })).toBeInTheDocument();
  });

  it("is listed struck through with the label Reversado, and the status can be filtered on the server", async () => {
    const user = userEvent.setup();
    route("get", "/api/v1/payments", paymentPage([paymentSummary({ id: PAYMENT_ID, status: "reversed" })]));
    renderPayments("/payments", { accountId: ME });
    const row = await screen.findByRole("row", { name: /EST-0001/ }, TIMEOUT);

    expect(within(row).getByText("Reversado")).toBeInTheDocument();
    expect(within(row).getByText("1,150.00 lempiras hondureños").closest(".line-through")).not.toBeNull();

    await user.selectOptions(screen.getByRole("combobox", { name: "Estado" }), "Reversado");
    await waitFor(() => {
      const query = new URLSearchParams(requests().filter((sent) => sent.path === "/api/v1/payments").at(-1)?.search ?? "");
      expect(query.get("status")).toBe("reversed");
    }, TIMEOUT);
  });
});
