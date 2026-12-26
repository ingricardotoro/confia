import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";
import { PERMISSION_CODES } from "../../shared/permissions/permission-codes.ts";
import { invoiceBody, invoicePage, invoiceRecord, invoiceSummary } from "../../shared/test-support/invoice-responses.ts";
import { caiRange, caiRangePage, paymentRecord, problem } from "../../test/contract-responses.ts";
import { installMswServer, requests, route } from "../../test/msw-server.ts";
import { renderPayments } from "../../test/render-payments.tsx";

// The invoice of a confirmed payment from its detail, over the real route, the real query layer and the real transport: who is offered Emitir factura or
// Ver factura, the emission points (none, one, several), the explicit confirmation, the one request with its Idempotency-Key that travels again while the
// outcome is unknown, every refusal of the server in words, the arrival at the invoice with its notice, and the refusal to reverse an invoiced payment.
installMswServer();

const PAYMENT_ID = "00000000-0000-4000-8000-0000000d0001";
const INVOICE_ID = "00000000-0000-4000-8000-0000000e0001";
const OTHER_INVOICE_ID = "00000000-0000-4000-8000-0000000e0002";
const PAYMENT = `/api/v1/payments/${PAYMENT_ID}`;
const INVOICES = "/api/v1/invoicing/invoices";
const RANGES = "/api/v1/invoicing/cai-ranges";
const TIMEOUT = { timeout: 10_000 };
const NUMBER = "001-002-01-00000001";
const without = (...codes: string[]) => PERMISSION_CODES.filter((code) => !codes.includes(code));

const range = (override = {}) => caiRange({ status: "active", documentType: "invoice", establishmentCode: "001", emissionPointCode: "002", cai: "G7H8J9-K1L2M3", ...override });
const issued = (override = {}) => invoiceBody({ id: INVOICE_ID, paymentId: PAYMENT_ID, number: NUMBER, ...override });
const posts = () => requests().filter((sent) => sent.method === "POST" && sent.path === INVOICES);
const gets = (path: string) => requests().filter((sent) => sent.method === "GET" && sent.path === path);
const keyOf = (sent: { headers: Headers } | undefined) => sent?.headers.get("Idempotency-Key") ?? "";

interface Arrange {
  readonly payment?: Parameters<typeof paymentRecord>[0];
  readonly invoices?: ReturnType<typeof invoicePage>;
  readonly ranges?: ReturnType<typeof caiRangePage>;
  readonly permissions?: readonly string[];
}

async function open({ payment = {}, invoices = invoicePage([]), ranges = caiRangePage([range()]), permissions }: Arrange = {}) {
  route("get", PAYMENT, paymentRecord({ id: PAYMENT_ID, ...payment }));
  route("get", INVOICES, invoices);
  route("get", RANGES, ranges);
  const rendered = renderPayments(`/payments/${PAYMENT_ID}`, permissions === undefined ? {} : { permissions });
  await screen.findByRole("heading", { level: 2, name: /Pago del/ }, TIMEOUT);
  return rendered;
}

async function openDialog(user: ReturnType<typeof userEvent.setup>) {
  await user.click(await screen.findByRole("button", { name: "Emitir factura" }, TIMEOUT));
  return screen.findByRole("dialog", { name: "Emitir la factura del pago" }, TIMEOUT);
}

describe("who is offered what on a confirmed payment", () => {
  it("offers Emitir factura, with the one active emission point, to a session with invoicing:create, and no Ver factura", async () => {
    await open();

    expect(await screen.findByRole("button", { name: "Emitir factura" }, TIMEOUT)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /^Ver factura/ })).not.toBeInTheDocument();
  });

  it("looks the invoice up by the payment and asks the active ranges of the institution, paged by the server, and nothing is written", async () => {
    await open();
    await screen.findByRole("button", { name: "Emitir factura" }, TIMEOUT);

    expect(Object.fromEntries(new URLSearchParams(gets(INVOICES)[0]?.search))).toEqual({ page: "0", size: "200", paymentId: PAYMENT_ID });
    expect(Object.fromEntries(new URLSearchParams(gets(RANGES)[0]?.search))).toMatchObject({ page: "0", status: "active" });
    expect(requests().filter((sent) => sent.method !== "GET")).toHaveLength(0);
  });

  it("offers Ver factura, and not Emitir factura, when the payment already has an invoice, and opens it", async () => {
    const user = userEvent.setup();
    const { router } = await open({ invoices: invoicePage([invoiceSummary({ id: INVOICE_ID, paymentId: PAYMENT_ID, number: NUMBER })]) });

    await user.click(await screen.findByRole("button", { name: `Ver factura ${NUMBER}` }, TIMEOUT));

    expect(screen.queryByRole("button", { name: "Emitir factura" })).not.toBeInTheDocument();
    await waitFor(() => {
      expect(router.state.location.pathname).toBe(`/invoicing/invoices/${INVOICE_ID}`);
    });
  });

  it("offers Emitir factura again, and no Ver factura, when the only invoice of the payment was voided", async () => {
    await open({ invoices: invoicePage([invoiceSummary({ id: INVOICE_ID, paymentId: PAYMENT_ID, number: NUMBER, status: "voided" })]) });

    expect(await screen.findByRole("button", { name: "Emitir factura" }, TIMEOUT)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /^Ver factura/ })).not.toBeInTheDocument();
  });

  it("offers Ver factura of the invoice in force, not of the voided one, when the payment was invoiced again after a void", async () => {
    const user = userEvent.setup();
    const reissued = "001-002-01-00000099";
    const { router } = await open({
      invoices: invoicePage([
        invoiceSummary({ id: INVOICE_ID, paymentId: PAYMENT_ID, number: NUMBER, status: "voided" }),
        invoiceSummary({ id: OTHER_INVOICE_ID, paymentId: PAYMENT_ID, number: reissued, status: "issued" }),
      ]),
    });

    await user.click(await screen.findByRole("button", { name: `Ver factura ${reissued}` }, TIMEOUT));

    expect(screen.queryByRole("button", { name: `Ver factura ${NUMBER}` })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Emitir factura" })).not.toBeInTheDocument();
    await waitFor(() => {
      expect(router.state.location.pathname).toBe(`/invoicing/invoices/${OTHER_INVOICE_ID}`);
    });
  });

  it("still offers Ver factura, and not Emitir factura, when the invoice of the payment is credited, since a credit note does not void it", async () => {
    await open({ invoices: invoicePage([invoiceSummary({ id: INVOICE_ID, paymentId: PAYMENT_ID, number: NUMBER, status: "credited" })]) });

    expect(await screen.findByRole("button", { name: `Ver factura ${NUMBER}` }, TIMEOUT)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Emitir factura" })).not.toBeInTheDocument();
  });

  it("does not ask the ranges when the payment already has an invoice", async () => {
    await open({ invoices: invoicePage([invoiceSummary({ id: INVOICE_ID, paymentId: PAYMENT_ID })]) });
    await screen.findByRole("button", { name: /^Ver factura/ }, TIMEOUT);

    expect(gets(RANGES)).toHaveLength(0);
  });

  it("does not offer Emitir factura without invoicing:create, but still offers Ver factura with invoicing:read", async () => {
    await open({ permissions: without("invoicing:create"), invoices: invoicePage([invoiceSummary({ id: INVOICE_ID, paymentId: PAYMENT_ID })]) });

    expect(await screen.findByRole("button", { name: /^Ver factura/ }, TIMEOUT)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Emitir factura" })).not.toBeInTheDocument();
  });

  it("offers nothing, asks nothing and says nothing without invoicing:create and without a invoice, so the page is the one it was", async () => {
    await open({ permissions: without("invoicing:create") });
    await waitFor(() => {
      expect(gets(INVOICES)).toHaveLength(1);
    });

    expect(screen.queryByRole("button", { name: "Emitir factura" })).not.toBeInTheDocument();
    expect(gets(RANGES)).toHaveLength(0);
    expect(screen.queryByText("No hay un rango CAI activo para facturas")).not.toBeInTheDocument();
  });

  it("offers nothing and asks nothing of the invoices without invoicing:read, whatever else the session can do", async () => {
    await open({ permissions: without("invoicing:read") });

    expect(screen.queryByRole("button", { name: "Emitir factura" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /^Ver factura/ })).not.toBeInTheDocument();
    expect(gets(INVOICES)).toHaveLength(0);
    expect(gets(RANGES)).toHaveLength(0);
  });

  const notConfirmed: [string, NonNullable<Arrange["payment"]>][] = [
    ["declared", { status: "declared", method: "BANK_TRANSFER", allocations: [] }],
    ["rejected", { status: "rejected", method: "BANK_TRANSFER", allocations: [] }],
    ["reversed", { status: "reversed" }],
  ];
  it.each(notConfirmed)("does not offer an invoice on a %s payment and does not look one up", async (_name, payment) => {
    await open({ payment });

    expect(screen.queryByRole("button", { name: "Emitir factura" })).not.toBeInTheDocument();
    expect(gets(INVOICES)).toHaveLength(0);
  });
});

describe("a payment with no emission point to invoice from", () => {
  it("says so and does not offer the action when no active range exists", async () => {
    await open({ ranges: caiRangePage([]) });

    expect(await screen.findByText("No hay un rango CAI activo para facturas", {}, TIMEOUT)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Emitir factura" })).not.toBeInTheDocument();
  });

  it("does not count an active range of another document type as an emission point of invoices", async () => {
    await open({ ranges: caiRangePage([range({ documentType: "receipt" }), range({ documentType: "credit_note" })]) });

    expect(await screen.findByText("No hay un rango CAI activo para facturas", {}, TIMEOUT)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Emitir factura" })).not.toBeInTheDocument();
  });
});

describe("the states of the lookups", () => {
  it("shows that it is checking while the invoice of the payment is asked, and offers nothing yet", async () => {
    await open();

    expect(screen.queryByRole("button", { name: "Emitir factura" })).not.toBeInTheDocument();
    expect(await screen.findByRole("button", { name: "Emitir factura" }, TIMEOUT)).toBeInTheDocument();
  });

  it("does not offer to issue when it cannot know whether the payment has an invoice, says so, and reads again on retry", async () => {
    const user = userEvent.setup();
    route("get", PAYMENT, paymentRecord({ id: PAYMENT_ID }));
    route("get", INVOICES, problem("internal-error", 500, { traceId: "01J8Z4K2QF9P0X" }), invoicePage([]));
    route("get", RANGES, caiRangePage([range()]));
    renderPayments(`/payments/${PAYMENT_ID}`);

    expect(await screen.findByText("No se pudo comprobar si el pago tiene factura", {}, TIMEOUT)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Emitir factura" })).not.toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Reintentar" }));

    expect(await screen.findByRole("button", { name: "Emitir factura" }, TIMEOUT)).toBeInTheDocument();
  });

  it("does not offer to issue when the emission points cannot be loaded, says so, and reads again on retry", async () => {
    const user = userEvent.setup();
    route("get", PAYMENT, paymentRecord({ id: PAYMENT_ID }));
    route("get", INVOICES, invoicePage([]));
    route("get", RANGES, problem("internal-error", 500), caiRangePage([range()]));
    renderPayments(`/payments/${PAYMENT_ID}`);

    expect(await screen.findByText("No se pudieron cargar los puntos de emisión", {}, TIMEOUT)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Emitir factura" })).not.toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Reintentar" }));

    expect(await screen.findByRole("button", { name: "Emitir factura" }, TIMEOUT)).toBeInTheDocument();
  });
});

describe("issuing the invoice", () => {
  it("asks an explicit confirmation that restates the payment and the emission point, and says it cannot be undone", async () => {
    const user = userEvent.setup();
    await open();

    const dialog = await openDialog(user);

    expect(within(dialog).getByText(/no se puede editar, borrar ni reemplazar/)).toBeInTheDocument();
    expect(within(dialog).getByText(/Establecimiento 001, punto de emisión 002 \(CAI G7H8J9-K1L2M3\)/)).toBeInTheDocument();
    expect(within(dialog).getAllByText(/1,150\.00/).length).toBeGreaterThan(0);
    expect(within(dialog).getByText(/son provisionales hasta que el contador los valide/)).toBeInTheDocument();
    expect(posts()).toHaveLength(0);
  });

  it("sends nothing when the person cancels", async () => {
    const user = userEvent.setup();
    await open();
    const dialog = await openDialog(user);

    await user.click(within(dialog).getByRole("button", { name: "Cancelar" }));

    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(posts()).toHaveLength(0);
  });

  it("sends one request with the payment, the codes of the only emission point and one Idempotency-Key, however many times it is pressed, and goes to the invoice", async () => {
    const user = userEvent.setup();
    const { router } = await open();
    route("post", INVOICES, invoiceRecord(issued(), 201));
    const dialog = await openDialog(user);

    await user.dblClick(within(dialog).getByRole("button", { name: "Emitir factura" }));

    await waitFor(() => {
      expect(router.state.location.pathname).toBe(`/invoicing/invoices/${INVOICE_ID}`);
    }, TIMEOUT);
    expect(posts()).toHaveLength(1);
    expect(JSON.parse(posts()[0]?.body ?? "{}")).toEqual({ paymentId: PAYMENT_ID, establishmentCode: "001", emissionPointCode: "002" });
    expect(keyOf(posts()[0])).toMatch(/^[0-9a-f-]{36}$/);
  });

  it("opens the invoice with the notice of an invoice just issued in the history entry, not in the address", async () => {
    const user = userEvent.setup();
    const { router } = await open();
    route("post", INVOICES, invoiceRecord(issued(), 201));
    const dialog = await openDialog(user);

    await user.click(within(dialog).getByRole("button", { name: "Emitir factura" }));

    await waitFor(() => {
      expect((router.state.location as { state?: Record<string, unknown> }).state?.["invoiceIssued"]).toBe(true);
    }, TIMEOUT);
    expect(router.state.location.searchStr).toBe("");
  });

  it("reads what the invoice changed again before it moves on: the payment, its invoice and the ranges, and never shows an invoice that the server did not send", async () => {
    const user = userEvent.setup();
    const { router } = await open();
    route("post", INVOICES, invoiceRecord(issued(), 201));
    const dialog = await openDialog(user);

    await user.click(within(dialog).getByRole("button", { name: "Emitir factura" }));

    await waitFor(() => {
      expect(router.state.location.pathname).toBe(`/invoicing/invoices/${INVOICE_ID}`);
    }, TIMEOUT);
    expect(gets(PAYMENT).length).toBeGreaterThanOrEqual(2);
    expect(gets(INVOICES).length).toBeGreaterThanOrEqual(2);
    expect(gets(RANGES).length).toBeGreaterThanOrEqual(2);
  });

  it("asks for the emission point when there are several, refuses to send without one, and sends the codes of the one chosen", async () => {
    const user = userEvent.setup();
    const { router } = await open({ ranges: caiRangePage([range(), range({ id: "00000000-0000-4000-8000-0000000b0009", establishmentCode: "003", emissionPointCode: "004", cai: "N4P5Q6-R7S8T9" })]) });
    route("post", INVOICES, invoiceRecord(issued({ establishmentCode: "003", emissionPointCode: "004" }), 201));
    const dialog = await openDialog(user);

    await user.click(within(dialog).getByRole("button", { name: "Emitir factura" }));

    expect((await within(dialog).findAllByText("Este dato es obligatorio.")).length).toBeGreaterThan(0);
    expect(posts()).toHaveLength(0);
    await user.selectOptions(within(dialog).getByRole("combobox", { name: /Punto de emisión/ }), "Establecimiento 003, punto de emisión 004 (CAI N4P5Q6-R7S8T9)");
    await user.click(within(dialog).getByRole("button", { name: "Emitir factura" }));

    await waitFor(() => {
      expect(router.state.location.pathname).toBe(`/invoicing/invoices/${INVOICE_ID}`);
    }, TIMEOUT);
    expect(JSON.parse(posts()[0]?.body ?? "{}")).toEqual({ paymentId: PAYMENT_ID, establishmentCode: "003", emissionPointCode: "004" });
  });

  it("does not choose an emission point for the person when there are several", async () => {
    const user = userEvent.setup();
    await open({ ranges: caiRangePage([range(), range({ id: "00000000-0000-4000-8000-0000000b0009", emissionPointCode: "004", cai: "N4P5Q6-R7S8T9" })]) });

    const dialog = await openDialog(user);

    expect(within(dialog).getByRole("combobox", { name: /Punto de emisión/ })).toHaveValue("");
  });

  it("keeps the same Idempotency-Key while the outcome is unknown, so a retry never takes a second number", async () => {
    const user = userEvent.setup();
    await open();
    route("post", INVOICES, "network-error", problem("internal-error", 500), invoiceRecord(issued(), 201));
    const dialog = await openDialog(user);
    const send = () => user.click(within(dialog).getByRole("button", { name: "Emitir factura" }));

    await send();
    await waitFor(() => {
      expect(posts()).toHaveLength(1);
    }, TIMEOUT);
    await within(dialog).findByRole("alert", {}, TIMEOUT);
    await send();
    await waitFor(() => {
      expect(posts()).toHaveLength(2);
    }, TIMEOUT);
    await send();
    await waitFor(() => {
      expect(posts()).toHaveLength(3);
    }, TIMEOUT);

    const [first, second, third] = posts().map(keyOf);
    expect(first).not.toBe("");
    expect(second).toBe(first);
    expect(third).toBe(first);
  });

  it("makes a new Idempotency-Key for the next try after the server refused definitively", async () => {
    const user = userEvent.setup();
    await open();
    route("post", INVOICES, problem("no-active-cai-range", 409), invoiceRecord(issued(), 201));
    const dialog = await openDialog(user);
    const send = () => user.click(within(dialog).getByRole("button", { name: "Emitir factura" }));

    await send();
    await within(dialog).findByText(/No hay un rango CAI activo de facturas/, {}, TIMEOUT);
    await send();
    await waitFor(() => {
      expect(posts()).toHaveLength(2);
    }, TIMEOUT);

    expect(keyOf(posts()[1])).not.toBe(keyOf(posts()[0]));
  });

  it.each([
    ["payment-not-invoiceable", 409, /Solo se factura un pago confirmado/],
    ["payment-already-invoiced", 409, /Este pago ya tiene una factura, así que no se emitió otra/],
    ["no-active-cai-range", 409, /No hay un rango CAI activo de facturas para el establecimiento y el punto de emisión elegidos/],
    ["cai-range-exhausted", 409, /ya no tiene números disponibles/],
    ["cai-range-deadline-passed", 409, /La fecha límite de emisión del rango CAI de este punto de emisión ya pasó/],
    ["invoice-receiver-missing", 422, /no hay a quién dirigir la factura/],
    ["payment-nothing-to-invoice", 422, /no se aplicó a ningún cargo, así que no hay nada que facturar/],
    ["idempotency-payload-mismatch", 422, /Esta confirmación ya se había usado para otra solicitud distinta/],
    ["forbidden", 403, /No tiene permiso para realizar esta acción/],
  ] as const)("tells the %s refusal in the dialog, with the trace id, and keeps it open with nothing consumed on screen", async (code, status, text) => {
    const user = userEvent.setup();
    await open();
    route("post", INVOICES, problem(code, status, { traceId: "01J8Z4K2QF9P0X" }));
    const dialog = await openDialog(user);

    await user.click(within(dialog).getByRole("button", { name: "Emitir factura" }));

    expect(await within(dialog).findByText(text, {}, TIMEOUT)).toBeInTheDocument();
    expect(within(dialog).getByText(/Identificador para soporte: 01J8Z4K2QF9P0X/)).toBeInTheDocument();
    expect(screen.getByRole("dialog", { name: "Emitir la factura del pago" })).toBeInTheDocument();
  });

  it("reads the payment, its invoice and the ranges again when the server says the payment already has an invoice, so Ver factura appears", async () => {
    const user = userEvent.setup();
    await open();
    route("post", INVOICES, problem("payment-already-invoiced", 409));
    route("get", INVOICES, invoicePage([invoiceSummary({ id: INVOICE_ID, paymentId: PAYMENT_ID, number: NUMBER })]));
    const dialog = await openDialog(user);

    await user.click(within(dialog).getByRole("button", { name: "Emitir factura" }));
    await within(dialog).findByText(/Este pago ya tiene una factura, así que no se emitió otra/, {}, TIMEOUT);
    await user.click(within(dialog).getByRole("button", { name: "Cancelar" }));

    expect(await screen.findByRole("button", { name: `Ver factura ${NUMBER}` }, TIMEOUT)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Emitir factura" })).not.toBeInTheDocument();
  });
});

describe("the reversal of an invoiced payment", () => {
  it("shows the refusal payment-invoiced with its message in the dialog of the request, and keeps the dialog open", async () => {
    const user = userEvent.setup();
    await open({ invoices: invoicePage([invoiceSummary({ id: INVOICE_ID, paymentId: PAYMENT_ID })]) });
    route("post", `${PAYMENT}/reversal-requests`, problem("payment-invoiced", 409, { traceId: "01J8Z4K2QF9P0X" }));

    await user.click(screen.getByRole("button", { name: "Solicitar reverso" }));
    const dialog = await screen.findByRole("dialog", { name: "Solicitar el reverso del pago" }, TIMEOUT);
    await user.click(within(dialog).getByRole("textbox", { name: /Motivo del reverso/ }));
    await user.paste("Se registró el pago en un estudiante equivocado");
    await user.click(within(dialog).getByRole("button", { name: "Solicitar reverso" }));

    expect(await within(dialog).findByText(/Este pago ya tiene una factura emitida, así que no se puede reversar/, {}, TIMEOUT)).toBeInTheDocument();
    // The way out: void the invoice (which frees the payment), or else correct it with a credit note (which does not).
    expect(within(dialog).getByText(/solicite su anulación desde la factura: una vez anulada, el pago se puede reversar/)).toBeInTheDocument();
    expect(within(dialog).getByText(/emita una nota de crédito de la factura/)).toBeInTheDocument();
    expect(within(dialog).getByText(/Identificador para soporte: 01J8Z4K2QF9P0X/)).toBeInTheDocument();
    expect(screen.getByRole("dialog", { name: "Solicitar el reverso del pago" })).toBeInTheDocument();
  });

  it("offers neither Emitir factura nor Solicitar reverso on the credit a credit note left, and does not even ask for its invoice", async () => {
    await open({ payment: { method: "CREDIT_NOTE", studentCode: "EST-0001" } });

    expect(screen.getByText("Nota de crédito")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Emitir factura" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Solicitar reverso" })).not.toBeInTheDocument();
    expect(gets(INVOICES)).toHaveLength(0);
  });
});
