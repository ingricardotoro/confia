import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { PERMISSION_CODES } from "../../shared/permissions/permission-codes.ts";
import { cashboxKeys } from "../../shared/query-keys/cashbox-keys.ts";
import { statementKeys, studentChargeKeys } from "../../shared/query-keys/charge-read-keys.ts";
import { invoiceKeys, invoiceVoidKeys } from "../../shared/query-keys/invoice-keys.ts";
import { paymentsReadKeys } from "../../shared/query-keys/payment-credit-keys.ts";
import {
  creditNoteSummary,
  decidedVoidRequestBody,
  invoiceBody,
  invoiceRecord,
  invoiceVoidPage,
  invoiceVoidRecord,
  invoiceVoidRequestBody,
} from "../../shared/test-support/invoice-responses.ts";
import { problem } from "../../test/contract-responses.ts";
import { installMswServer, requests, route } from "../../test/msw-server.ts";
import { renderFeature } from "../../test/render-feature.tsx";
import { invoicingFeature } from "./feature.tsx";

// The void of an invoice over the real routes, the real query layer and the real transport: who is offered «Solicitar anulación» (the permission and the state of the invoice), the
// request with its reason and its words (checked here and sent once with its Idempotency-Key, which travels again while the outcome is unknown), who is offered the decision (the
// permission, and neither who asked nor who issued), the approval that asks for the word ANULAR and changes a fiscal document (so the invoices, the requests and the payments are read
// again, and nothing of the ledger), the rejection, every refusal told in the dialog, and the inbox the server pages, filters and orders (all of it in the address). The invoice is fictitious.
installMswServer();

const ID = "00000000-0000-4000-8000-0000000e0001";
const REQ = "00000000-0000-4000-8000-0000000f0001";
const OTHER_REQ = "00000000-0000-4000-8000-0000000f0002";
const ISSUER = "00000000-0000-4000-8000-0000000000a1";
const ME = "00000000-0000-4000-8000-0000000000a9";
const ASKER = "00000000-0000-4000-8000-0000000000a3";
const NUMBER = "001-002-01-00000007";
const INVOICE = `/api/v1/invoicing/invoices/${ID}`;
const REQUESTS = `${INVOICE}/void-requests`;
const LIST = "/api/v1/invoicing/void-requests";
const APPROVAL = `${LIST}/${REQ}/approval`;
const REJECTION = `${LIST}/${REQ}/rejection`;
const TIMEOUT = { timeout: 10_000 };
const TEXT = "La factura se emitió con el receptor equivocado";
const without = (...codes: string[]) => PERMISSION_CODES.filter((code) => !codes.includes(code));
const only = (...codes: string[]) => PERMISSION_CODES.filter((code) => codes.includes(code));
type User = ReturnType<typeof userEvent.setup>;

const invoice = (override = {}) => invoiceBody({ id: ID, number: NUMBER, issuedBy: ISSUER, ...override });
const pending = (override = {}) => invoiceVoidRequestBody({ id: REQ, invoiceId: ID, invoiceNumber: NUMBER, issuedBy: ISSUER, requestedBy: ASKER, ...override });
const decided = (outcome: "APPROVED" | "REJECTED") => decidedVoidRequestBody(outcome, { id: REQ, invoiceId: ID, invoiceNumber: NUMBER, issuedBy: ISSUER, requestedBy: ASKER });
const posts = (path: string) => requests().filter((sent) => sent.method === "POST" && sent.path === path);
const keyOf = (sent: { headers: Headers } | undefined) => sent?.headers.get("Idempotency-Key") ?? "";
const invoiceReads = () => requests().filter((sent) => sent.method === "GET" && sent.path === INVOICE);
const invalidatedKeys = (spy: { mock: { calls: readonly (readonly [({ queryKey?: unknown } | undefined)?, unknown?])[] } }) => spy.mock.calls.map(([filter]) => filter?.queryKey);

async function open(first = invoice(), options: { permissions?: readonly string[]; accountId?: string } = {}) {
  route("get", INVOICE, invoiceRecord(first));
  const rendered = renderFeature(invoicingFeature, `/invoicing/invoices/${ID}`, {
    accountId: options.accountId ?? ME,
    ...(options.permissions === undefined ? {} : { permissions: options.permissions }),
  });
  await screen.findByRole("heading", { level: 2, name: NUMBER }, TIMEOUT);
  return rendered;
}

async function openForm(user: User) {
  await user.click(await screen.findByRole("button", { name: "Solicitar anulación" }, TIMEOUT));
  return screen.findByRole("dialog", { name: "Solicitar la anulación de la factura" }, TIMEOUT);
}

async function fill(user: User, dialog: HTMLElement, reason = "issued_in_error", text = TEXT) {
  await user.selectOptions(within(dialog).getByRole("combobox", { name: /^Motivo/ }), reason);
  await user.click(within(dialog).getByRole("textbox", { name: /^Explicación/ }));
  await user.paste(text);
}

const submit = (user: User, dialog: HTMLElement) => user.click(within(dialog).getByRole("button", { name: "Solicitar anulación" }));

describe("who is offered the request to void", () => {
  it("offers «Solicitar anulación» to a session with invoicing:request-void on an issued invoice with no credit notes and no pending request", async () => {
    await open(invoice(), { permissions: only("invoicing:read", "invoicing:request-void") });

    expect(screen.getByRole("button", { name: "Solicitar anulación" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Aprobar" })).not.toBeInTheDocument();
  });

  it("offers it to a session with invoicing:void alone, because the Accountant and the Super Administrator hold no invoicing:request-void", async () => {
    await open(invoice(), { permissions: only("invoicing:read", "invoicing:void") });

    expect(screen.getByRole("button", { name: "Solicitar anulación" })).toBeInTheDocument();
  });

  it("offers nothing to a session with neither permission, and shows nothing about the void of an invoice nobody asked to void", async () => {
    await open(invoice(), { permissions: without("invoicing:request-void", "invoicing:void") });

    expect(screen.queryByRole("button", { name: "Solicitar anulación" })).not.toBeInTheDocument();
    expect(screen.queryByRole("region", { name: "Anulación" })).not.toBeInTheDocument();
  });

  it.each([
    ["a voided invoice", invoice({ status: "voided" })],
    ["a credited invoice", invoice({ status: "credited" })],
    ["an invoice with credit notes", invoice({ creditNotes: [creditNoteSummary()] })],
    ["an invoice with a pending request", invoice({ voidRequest: pending() })],
  ])("offers nothing on %s", async (_name, row) => {
    await open(row);

    expect(screen.queryByRole("button", { name: "Solicitar anulación" })).not.toBeInTheDocument();
  });

  it("still offers it when the latest request was rejected", async () => {
    await open(invoice({ voidRequest: decided("REJECTED") }));

    expect(screen.getByRole("button", { name: "Solicitar anulación" })).toBeInTheDocument();
    expect(screen.getByText("La última solicitud de anulación fue rechazada. La factura sigue emitida.")).toBeInTheDocument();
  });

  it("shows a voided invoice as voided, with its approved request, and offers no credit note on it", async () => {
    await open(invoice({ status: "voided", voidRequest: decided("APPROVED") }));

    expect(screen.getByText(/Esta factura está anulada. Su número queda consumido y no se reutiliza/)).toBeInTheDocument();
    expect(screen.getAllByText("Anulada").length).toBeGreaterThan(0);
    expect(screen.queryByRole("button", { name: "Emitir nota de crédito" })).not.toBeInTheDocument();
  });
});

describe("the request form", () => {
  it("offers the four reasons of the catalog and sends nothing by opening", async () => {
    const user = userEvent.setup();
    await open();

    const dialog = await openForm(user);
    const options = within(within(dialog).getByRole("combobox", { name: /^Motivo/ })).getAllByRole("option").map((option) => option.textContent);

    expect(options).toEqual(["Elija un motivo", "Datos del receptor incorrectos", "Pago registrado por error", "Factura emitida por error", "Otro"]);
    expect(posts(REQUESTS)).toHaveLength(0);
  });

  it("sends nothing and marks both fields when the form is empty", async () => {
    const user = userEvent.setup();
    await open();
    const dialog = await openForm(user);

    await submit(user, dialog);

    await waitFor(() => {
      expect(within(dialog).getByRole("combobox", { name: /^Motivo/ })).toHaveAttribute("aria-invalid", "true");
    });
    expect(within(dialog).getByRole("textbox", { name: /^Explicación/ })).toHaveAttribute("aria-invalid", "true");
    expect(posts(REQUESTS)).toHaveLength(0);
  });

  it("refuses an explanation of 19 characters and sends nothing", async () => {
    const user = userEvent.setup();
    await open();
    const dialog = await openForm(user);

    await fill(user, dialog, "other", "x".repeat(19));
    await submit(user, dialog);

    await waitFor(() => {
      expect(within(dialog).getByRole("textbox", { name: /^Explicación/ })).toHaveAttribute("aria-invalid", "true");
    });
    expect(posts(REQUESTS)).toHaveLength(0);
  });

  it("sends one request with the reason, the words stripped of their border spaces and one Idempotency-Key however many times it is pressed, tells that nothing changed yet and shows the pending request", async () => {
    const user = userEvent.setup();
    await open();
    route("post", REQUESTS, invoiceVoidRecord(pending(), 201));
    route("get", INVOICE, invoiceRecord(invoice({ voidRequest: pending() })));
    const dialog = await openForm(user);
    await fill(user, dialog, "issued_in_error", `  ${TEXT}  `);

    await user.dblClick(within(dialog).getByRole("button", { name: "Solicitar anulación" }));

    expect(await screen.findByText(/La solicitud de anulación quedó registrada y pendiente\. No cambió nada todavía/, {}, TIMEOUT)).toBeInTheDocument();
    expect(posts(REQUESTS)).toHaveLength(1);
    expect(JSON.parse(posts(REQUESTS)[0]?.body ?? "{}")).toEqual({ reason: "issued_in_error", reasonText: TEXT });
    expect(keyOf(posts(REQUESTS)[0])).toMatch(/^[0-9a-f-]{36}$/);
    await waitFor(() => {
      expect(screen.getByText("Pendiente de decisión")).toBeInTheDocument();
    }, TIMEOUT);
    expect(screen.queryByRole("button", { name: "Solicitar anulación" })).not.toBeInTheDocument();
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });

  it("reads again the invoices and the requests, and nothing of the ledger, once the server confirms", async () => {
    const user = userEvent.setup();
    const { queryClient } = await open();
    const invalidate = vi.spyOn(queryClient, "invalidateQueries");
    route("post", REQUESTS, invoiceVoidRecord(pending(), 201));
    const dialog = await openForm(user);
    await fill(user, dialog);

    await submit(user, dialog);

    await waitFor(() => {
      expect(posts(REQUESTS)).toHaveLength(1);
    }, TIMEOUT);
    await waitFor(() => {
      expect(invoiceReads().length).toBeGreaterThan(1);
    }, TIMEOUT);
    const keys = invalidatedKeys(invalidate);
    expect(keys).toContainEqual(invoiceKeys.all);
    expect(keys).toContainEqual(invoiceVoidKeys.all);
    expect(keys).not.toContainEqual(statementKeys.all);
    expect(keys).not.toContainEqual(studentChargeKeys.all);
    expect(keys).not.toContainEqual(cashboxKeys.all);
  });

  it("keeps the same Idempotency-Key while the outcome is unknown, so a retry never records a second request", async () => {
    const user = userEvent.setup();
    await open();
    route("post", REQUESTS, "network-error", problem("internal-error", 500), problem("internal-error", 500));
    const dialog = await openForm(user);
    await fill(user, dialog);

    await submit(user, dialog);
    await within(dialog).findByRole("alert", {}, TIMEOUT);
    await submit(user, dialog);
    await waitFor(() => {
      expect(posts(REQUESTS)).toHaveLength(2);
    }, TIMEOUT);
    await submit(user, dialog);
    await waitFor(() => {
      expect(posts(REQUESTS)).toHaveLength(3);
    }, TIMEOUT);

    const [first, second, third] = posts(REQUESTS).map(keyOf);
    expect(first).not.toBe("");
    expect(second).toBe(first);
    expect(third).toBe(first);
  });

  it("makes a new Idempotency-Key for the next try after the server refused definitively", async () => {
    const user = userEvent.setup();
    await open();
    route("post", REQUESTS, problem("invoice-void-window-closed", 409));
    const dialog = await openForm(user);
    await fill(user, dialog);

    await submit(user, dialog);
    await within(dialog).findByRole("alert", {}, TIMEOUT);
    await submit(user, dialog);
    await waitFor(() => {
      expect(posts(REQUESTS)).toHaveLength(2);
    }, TIMEOUT);

    const [first, second] = posts(REQUESTS).map(keyOf);
    expect(second).not.toBe(first);
  });

  it.each([
    ["invoice-void-window-closed", 409, /solo el mismo día de Honduras en que se emitió/],
    ["invoice-has-credit-notes", 409, /se corrige con una nota de crédito/],
    ["invoice-void-request-pending", 409, /ya tiene una solicitud de anulación pendiente/],
    ["fiscal-document-already-voided", 409, /La factura ya está anulada/],
    ["invoice-void-reason-invalid", 422, /El motivo no es válido/],
  ] as const)("tells the refusal %s in the dialog, with its own text and the trace id", async (code, status, text) => {
    const user = userEvent.setup();
    await open();
    route("post", REQUESTS, problem(code, status, { traceId: "01J8Z4K2QF9P0X" }));
    const dialog = await openForm(user);
    await fill(user, dialog);

    await submit(user, dialog);

    const alert = await within(dialog).findByRole("alert", {}, TIMEOUT);
    expect(alert).toHaveTextContent(text);
    expect(alert).toHaveTextContent("Identificador para soporte: 01J8Z4K2QF9P0X");
  });

  it("reads the invoice again when the server says it is no longer as the screen assumed", async () => {
    const user = userEvent.setup();
    await open();
    route("post", REQUESTS, problem("invoice-has-credit-notes", 409));
    const dialog = await openForm(user);
    await fill(user, dialog);
    const before = invoiceReads().length;

    await submit(user, dialog);

    await waitFor(() => {
      expect(invoiceReads().length).toBeGreaterThan(before);
    }, TIMEOUT);
  });

  it("closes without sending anything when the person cancels", async () => {
    const user = userEvent.setup();
    await open();
    const dialog = await openForm(user);
    await fill(user, dialog);

    await user.click(within(dialog).getByRole("button", { name: "Cancelar" }));

    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    });
    expect(posts(REQUESTS)).toHaveLength(0);
  });
});

describe("who is offered the decision of a request from the invoice", () => {
  it("offers Aprobar and Rechazar on a pending request to a session with invoicing:void that neither asked nor issued the invoice", async () => {
    await open(invoice({ voidRequest: pending() }));

    expect(screen.getByRole("button", { name: "Aprobar" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Rechazar" })).toBeInTheDocument();
  });

  it("offers nothing to who asked, and says that another person must decide", async () => {
    await open(invoice({ voidRequest: pending() }), { accountId: ASKER });

    expect(screen.queryByRole("button", { name: "Aprobar" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Rechazar" })).not.toBeInTheDocument();
    expect(screen.getByText("Usted hizo esta solicitud, así que otra persona debe decidirla.")).toBeInTheDocument();
  });

  it("offers nothing to who issued the invoice, and says that another person must decide", async () => {
    await open(invoice({ voidRequest: pending() }), { accountId: ISSUER });

    expect(screen.queryByRole("button", { name: "Aprobar" })).not.toBeInTheDocument();
    expect(screen.getByText("Usted emitió esta factura, así que otra persona debe decidir su anulación.")).toBeInTheDocument();
  });

  it("offers nothing to a session with invoicing:request-void but not invoicing:void, such as the Cashier", async () => {
    await open(invoice({ voidRequest: pending() }), { permissions: only("invoicing:read", "invoicing:request-void") });

    expect(screen.queryByRole("button", { name: "Aprobar" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Rechazar" })).not.toBeInTheDocument();
  });

  it("offers nothing on a request that expired", async () => {
    await open(invoice({ voidRequest: pending({ status: "EXPIRED" }) }));

    expect(screen.queryByRole("button", { name: "Aprobar" })).not.toBeInTheDocument();
  });
});

describe("the approval of a request from the invoice", () => {
  async function toApproval(user: User) {
    const rendered = await open(invoice({ voidRequest: pending() }));
    await user.click(screen.getByRole("button", { name: "Aprobar" }));
    const dialog = await screen.findByRole("dialog", { name: "Anular la factura" }, TIMEOUT);
    return { ...rendered, dialog };
  }
  const word = (dialog: HTMLElement) => within(dialog).getByLabelText(/Para confirmar, escribir ANULAR/);

  it("restates the request, says what approving does, keeps the button disabled until ANULAR is typed, and sends nothing before", async () => {
    const user = userEvent.setup();
    const { dialog } = await toApproval(user);

    expect(within(dialog).getByText(TEXT)).toBeInTheDocument();
    expect(within(dialog).getByText(/No se registra nada en el libro mayor/)).toBeInTheDocument();
    const confirm = within(dialog).getByRole("button", { name: "Anular la factura" });
    expect(confirm).toBeDisabled();
    await user.type(word(dialog), "anular");
    expect(confirm).toBeDisabled();
    await user.clear(word(dialog));
    await user.type(word(dialog), "ANULAR");
    expect(confirm).toBeEnabled();
    expect(posts(APPROVAL)).toHaveLength(0);
  });

  it("sends the approval once with no body and one Idempotency-Key, and shows the invoice voided", async () => {
    const user = userEvent.setup();
    const { dialog } = await toApproval(user);
    route("post", APPROVAL, invoiceVoidRecord(decided("APPROVED")));
    route("get", INVOICE, invoiceRecord(invoice({ status: "voided", voidRequest: decided("APPROVED") })));
    await user.type(word(dialog), "ANULAR");

    await user.dblClick(within(dialog).getByRole("button", { name: "Anular la factura" }));

    expect(await screen.findByText("La factura quedó anulada. Su número no se reutiliza.", {}, TIMEOUT)).toBeInTheDocument();
    expect(posts(APPROVAL)).toHaveLength(1);
    expect(posts(APPROVAL)[0]?.body).toBe("");
    expect(keyOf(posts(APPROVAL)[0])).toMatch(/^[0-9a-f-]{36}$/);
    await waitFor(() => {
      expect(screen.getByText(/Esta factura está anulada/)).toBeInTheDocument();
    }, TIMEOUT);
    expect(screen.queryByRole("button", { name: "Aprobar" })).not.toBeInTheDocument();
  });

  it("reads again the invoices, the requests and the payments, and nothing of the ledger, once the server confirms", async () => {
    const user = userEvent.setup();
    const { dialog, queryClient } = await toApproval(user);
    const invalidate = vi.spyOn(queryClient, "invalidateQueries");
    route("post", APPROVAL, invoiceVoidRecord(decided("APPROVED")));
    await user.type(word(dialog), "ANULAR");

    await user.click(within(dialog).getByRole("button", { name: "Anular la factura" }));

    await waitFor(() => {
      expect(posts(APPROVAL)).toHaveLength(1);
    }, TIMEOUT);
    await waitFor(() => {
      expect(queryClient.isMutating()).toBe(0);
    }, TIMEOUT);
    const keys = invalidatedKeys(invalidate);
    expect(keys).toContainEqual(invoiceKeys.all);
    expect(keys).toContainEqual(invoiceVoidKeys.all);
    expect(keys).toContainEqual(paymentsReadKeys.all);
    expect(keys).not.toContainEqual(statementKeys.all);
    expect(keys).not.toContainEqual(studentChargeKeys.all);
    expect(keys).not.toContainEqual(cashboxKeys.all);
  });

  it("keeps the same Idempotency-Key when the answer never arrived", async () => {
    const user = userEvent.setup();
    const { dialog } = await toApproval(user);
    route("post", APPROVAL, "network-error", invoiceVoidRecord(decided("APPROVED")));
    await user.type(word(dialog), "ANULAR");

    await user.click(within(dialog).getByRole("button", { name: "Anular la factura" }));
    await within(dialog).findByRole("alert", {}, TIMEOUT);
    await user.click(within(dialog).getByRole("button", { name: "Anular la factura" }));

    await waitFor(() => {
      expect(posts(APPROVAL)).toHaveLength(2);
    }, TIMEOUT);
    expect(keyOf(posts(APPROVAL)[1])).toBe(keyOf(posts(APPROVAL)[0]));
  });

  it.each([
    ["invoice-void-issuer-cannot-decide", 403, /Quien emitió la factura no puede decidir su anulación/],
    ["invoice-void-requester-cannot-decide", 403, /Quien solicitó la anulación no puede decidirla/],
    ["invoice-void-request-already-decided", 409, /ya fue aprobada o rechazada/],
    ["invoice-void-request-expired", 409, /La solicitud venció/],
    ["invoice-void-window-closed", 409, /solo el mismo día de Honduras/],
  ] as const)("tells the refusal %s in the dialog and keeps it open", async (code, status, text) => {
    const user = userEvent.setup();
    const { dialog } = await toApproval(user);
    route("post", APPROVAL, problem(code, status));
    await user.type(word(dialog), "ANULAR");

    await user.click(within(dialog).getByRole("button", { name: "Anular la factura" }));

    expect(await within(dialog).findByRole("alert", {}, TIMEOUT)).toHaveTextContent(text);
    expect(screen.getByRole("dialog", { name: "Anular la factura" })).toBeInTheDocument();
  });

  it("closes without sending anything when the person cancels, and forgets the word", async () => {
    const user = userEvent.setup();
    const { dialog } = await toApproval(user);
    await user.type(word(dialog), "ANULAR");

    await user.click(within(dialog).getByRole("button", { name: "Cancelar" }));
    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    });
    await user.click(screen.getByRole("button", { name: "Aprobar" }));

    expect(word(await screen.findByRole("dialog", { name: "Anular la factura" }))).toHaveValue("");
    expect(posts(APPROVAL)).toHaveLength(0);
  });
});

describe("the rejection of a request from the invoice", () => {
  it("sends the rejection once with no body and one Idempotency-Key, tells that the invoice stays issued, and reads no payment again", async () => {
    const user = userEvent.setup();
    const { queryClient } = await open(invoice({ voidRequest: pending() }));
    const invalidate = vi.spyOn(queryClient, "invalidateQueries");
    route("post", REJECTION, invoiceVoidRecord(decided("REJECTED")));
    await user.click(screen.getByRole("button", { name: "Rechazar" }));
    const dialog = await screen.findByRole("dialog", { name: "Rechazar la anulación" }, TIMEOUT);

    await user.dblClick(within(dialog).getByRole("button", { name: "Rechazar anulación" }));

    expect(await screen.findByText("La solicitud de anulación quedó rechazada. La factura sigue emitida.", {}, TIMEOUT)).toBeInTheDocument();
    expect(posts(REJECTION)).toHaveLength(1);
    expect(posts(REJECTION)[0]?.body).toBe("");
    expect(keyOf(posts(REJECTION)[0])).toMatch(/^[0-9a-f-]{36}$/);
    const keys = invalidatedKeys(invalidate);
    expect(keys).toContainEqual(invoiceKeys.all);
    expect(keys).not.toContainEqual(paymentsReadKeys.all);
  });

  it("tells a refusal in the dialog", async () => {
    const user = userEvent.setup();
    await open(invoice({ voidRequest: pending() }));
    route("post", REJECTION, problem("invoice-void-request-already-decided", 409));
    await user.click(screen.getByRole("button", { name: "Rechazar" }));
    const dialog = await screen.findByRole("dialog", { name: "Rechazar la anulación" }, TIMEOUT);

    await user.click(within(dialog).getByRole("button", { name: "Rechazar anulación" }));

    expect(await within(dialog).findByRole("alert", {}, TIMEOUT)).toHaveTextContent(/ya fue aprobada o rechazada/);
  });
});

describe("the inbox of void requests", () => {
  const MINE = pending();
  const THEIRS = pending({ id: OTHER_REQ, invoiceNumber: "001-002-01-00000008", status: "EXPIRED", reason: "other" });
  const lists = () => requests().filter((sent) => sent.method === "GET" && sent.path === LIST);
  const lastQuery = () => new URLSearchParams(lists().at(-1)?.search ?? "");

  async function openList(path = "/invoicing/void-requests", rows: unknown[] = [MINE, THEIRS]) {
    route("get", LIST, invoiceVoidPage(rows));
    const rendered = renderFeature(invoicingFeature, path, { accountId: ME });
    const table = await screen.findByRole("table", { name: "Solicitudes de anulación de factura" }, TIMEOUT);
    await waitFor(() => {
      expect(table).not.toHaveAttribute("aria-busy");
    }, TIMEOUT);
    return rendered;
  }

  it("shows each request with its reason and state, and reads the first page with the default order from the server", async () => {
    await openList();

    const row = within(screen.getByRole("row", { name: /001-002-01-00000008/ }));
    expect(row.getByText("Vencida")).toBeInTheDocument();
    expect(row.getByText("Otro")).toBeInTheDocument();
    expect(lastQuery().get("page")).toBe("0");
    expect(lastQuery().get("size")).toBe("25");
    expect(lastQuery().has("status")).toBe(false);
    expect(lastQuery().has("sort")).toBe(false);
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

  it("reads the status, the order and the page from the address and asks the server for them", async () => {
    await openList("/invoicing/void-requests?status=PENDING&sort=requestedAt:asc&page=2&pageSize=50");

    expect(lastQuery().get("status")).toBe("PENDING");
    expect(lastQuery().get("sort")).toBe("requestedAt,asc");
    expect(lastQuery().get("page")).toBe("1");
    expect(lastQuery().get("size")).toBe("50");
  });

  it("drops an order and a status the server does not take", async () => {
    await openList("/invoicing/void-requests?sort=reason:desc&status=ARCHIVED");

    expect(lastQuery().has("sort")).toBe(false);
    expect(lastQuery().has("status")).toBe(false);
  });

  it("shows the empty state with its way forward when there are no requests", async () => {
    route("get", LIST, invoiceVoidPage([]));
    renderFeature(invoicingFeature, "/invoicing/void-requests", { accountId: ME });

    expect(await screen.findByText("Todavía no hay solicitudes de anulación", {}, TIMEOUT)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Ir a los pagos" })).toBeInTheDocument();
  });

  it("offers no way forward in the empty state to a session that can neither ask nor decide", async () => {
    route("get", LIST, invoiceVoidPage([]));
    renderFeature(invoicingFeature, "/invoicing/void-requests", { accountId: ME, permissions: without("invoicing:request-void", "invoicing:void") });

    expect(await screen.findByText("Todavía no hay solicitudes de anulación", {}, TIMEOUT)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Ir a los pagos" })).not.toBeInTheDocument();
  });

  it("shows the error state with the trace id, and Retry loads the list", async () => {
    const user = userEvent.setup();
    route("get", LIST, problem("internal-error", 500, { traceId: "01J8Z4K2QF9P0X" }), invoiceVoidPage([MINE]));
    renderFeature(invoicingFeature, "/invoicing/void-requests", { accountId: ME });

    expect(await screen.findByText("No se pudieron cargar las solicitudes de anulación", {}, { timeout: 20_000 })).toBeInTheDocument();
    expect(screen.getByText(/Identificador para soporte: 01J8Z4K2QF9P0X/)).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Reintentar" }));

    expect(await screen.findByRole("row", { name: /001-002-01-00000007/ }, TIMEOUT)).toBeInTheDocument();
  });

  it("opens the detail of a request from the link of its invoice", async () => {
    const user = userEvent.setup();
    const { router } = await openList();
    route("get", `${LIST}/${REQ}`, invoiceVoidRecord(MINE));

    await user.click(within(screen.getByRole("row", { name: /001-002-01-00000007/ })).getByRole("link"));

    await waitFor(() => {
      expect(router.state.location.pathname).toBe(`/invoicing/void-requests/${REQ}`);
    }, TIMEOUT);
  });
});

describe("the detail of a void request", () => {
  async function openDetail(row = pending(), options: { permissions?: readonly string[]; accountId?: string } = {}) {
    route("get", `${LIST}/${row.id}`, invoiceVoidRecord(row));
    const rendered = renderFeature(invoicingFeature, `/invoicing/void-requests/${row.id}`, {
      accountId: options.accountId ?? ME,
      ...(options.permissions === undefined ? {} : { permissions: options.permissions }),
    });
    await screen.findByRole("heading", { level: 2, name: `Anulación de la factura ${NUMBER}` }, TIMEOUT);
    return rendered;
  }

  it("offers Aprobar and Rechazar on a pending request to a session with invoicing:void that neither asked nor issued", async () => {
    await openDetail();

    expect(screen.getByRole("button", { name: "Aprobar" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Rechazar" })).toBeInTheDocument();
    expect(screen.getByText(TEXT)).toBeInTheDocument();
  });

  it.each([
    ["who asked", { accountId: ASKER }],
    ["who issued the invoice", { accountId: ISSUER }],
    ["a role without invoicing:void", { permissions: without("invoicing:void") }],
  ])("offers no decision to %s", async (_name, options) => {
    await openDetail(pending(), options);

    expect(screen.queryByRole("button", { name: "Aprobar" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Rechazar" })).not.toBeInTheDocument();
  });

  it("approves it after the word ANULAR, tells the person, and reads the request again showing it approved", async () => {
    const user = userEvent.setup();
    await openDetail();
    route("post", APPROVAL, invoiceVoidRecord(decided("APPROVED")));
    route("get", `${LIST}/${REQ}`, invoiceVoidRecord(decided("APPROVED")));
    await user.click(screen.getByRole("button", { name: "Aprobar" }));
    const dialog = await screen.findByRole("dialog", { name: "Anular la factura" }, TIMEOUT);
    await user.type(within(dialog).getByLabelText(/Para confirmar, escribir ANULAR/), "ANULAR");

    await user.click(within(dialog).getByRole("button", { name: "Anular la factura" }));

    expect(await screen.findByText("La factura quedó anulada. Su número no se reutiliza.", {}, TIMEOUT)).toBeInTheDocument();
    expect(posts(APPROVAL)).toHaveLength(1);
    await waitFor(() => {
      expect(screen.getByText(/Esta solicitud fue aprobada: la factura quedó anulada/)).toBeInTheDocument();
    }, TIMEOUT);
  });

  it("rejects it, tells the person, and reads the request again", async () => {
    const user = userEvent.setup();
    await openDetail();
    route("post", REJECTION, invoiceVoidRecord(decided("REJECTED")));
    route("get", `${LIST}/${REQ}`, invoiceVoidRecord(decided("REJECTED")));
    await user.click(screen.getByRole("button", { name: "Rechazar" }));
    const dialog = await screen.findByRole("dialog", { name: "Rechazar la anulación" }, TIMEOUT);

    await user.click(within(dialog).getByRole("button", { name: "Rechazar anulación" }));

    expect(await screen.findByText("La solicitud de anulación quedó rechazada. La factura sigue emitida.", {}, TIMEOUT)).toBeInTheDocument();
    expect(posts(REJECTION)).toHaveLength(1);
  });

  it("says the request does not exist when the server answers 404", async () => {
    route("get", `${LIST}/${REQ}`, problem("resource-not-found", 404));
    renderFeature(invoicingFeature, `/invoicing/void-requests/${REQ}`, { accountId: ME });

    expect(await screen.findByText("No encontramos esta solicitud", {}, TIMEOUT)).toBeInTheDocument();
  });

  it("says that the person has no permission when the server answers 403", async () => {
    route("get", `${LIST}/${REQ}`, problem("forbidden", 403));
    renderFeature(invoicingFeature, `/invoicing/void-requests/${REQ}`, { accountId: ME });

    expect(await screen.findByText("No tiene acceso a las facturas", {}, TIMEOUT)).toBeInTheDocument();
  });

  it("shows the error with a retry when the load fails", async () => {
    const user = userEvent.setup();
    route("get", `${LIST}/${REQ}`, problem("internal-error", 500, { traceId: "01J8Z4K2QF9P0X" }), invoiceVoidRecord(pending()));
    renderFeature(invoicingFeature, `/invoicing/void-requests/${REQ}`, { accountId: ME });

    expect(await screen.findByText("No se pudo cargar la solicitud de anulación", {}, { timeout: 20_000 })).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Reintentar" }));

    expect(await screen.findByRole("heading", { level: 2, name: `Anulación de la factura ${NUMBER}` }, TIMEOUT)).toBeInTheDocument();
  });

  it("opens the invoice from the detail", async () => {
    const user = userEvent.setup();
    const { router } = await openDetail();
    route("get", INVOICE, invoiceRecord(invoice()));

    await user.click(screen.getByRole("button", { name: "Ver la factura" }));

    await waitFor(() => {
      expect(router.state.location.pathname).toBe(`/invoicing/invoices/${ID}`);
    }, TIMEOUT);
  });
});
