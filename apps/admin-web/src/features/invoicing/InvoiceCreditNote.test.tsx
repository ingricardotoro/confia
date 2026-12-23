import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";
import { PERMISSION_CODES } from "../../shared/permissions/permission-codes.ts";
import { creditNoteBody, creditNoteRecord, creditNoteSummary, invoiceBody, invoiceLine, invoiceRecord } from "../../shared/test-support/invoice-responses.ts";
import { problem } from "../../test/contract-responses.ts";
import { installMswServer, requests, route } from "../../test/msw-server.ts";
import { renderFeature } from "../../test/render-feature.tsx";
import { invoicingFeature } from "./feature.tsx";

// The credit note from the detail of an invoice, over the real route, the real query layer and the real transport: who is offered «Emitir nota de crédito», the
// amount per line bounded by what is left of it (judged as text), the reason, the explicit second step, the one request with its Idempotency-Key that travels again
// while the outcome is unknown, every refusal of the server in words, the arrival at the note and the notes the invoice lists. The invoice here is fictitious.
installMswServer();

const ID = "00000000-0000-4000-8000-0000000e0001";
const NOTE_ID = "00000000-0000-4000-8000-0000000f0001";
const INVOICE = `/api/v1/invoicing/invoices/${ID}`;
const NOTES = `${INVOICE}/credit-notes`;
const PATH = `/invoicing/invoices/${ID}`;
const TIMEOUT = { timeout: 10_000 };
const NUMBER = "001-002-01-00000007";
const HNL = (amount: string) => ({ amount, currency: "HNL" as const });
const without = (...codes: string[]) => PERMISSION_CODES.filter((code) => !codes.includes(code));

const taxed = invoiceLine({ lineNumber: 1, lineTotal: HNL("1150.00"), uncreditedTotal: HNL("1150.00") });
const exempt = invoiceLine({
  lineNumber: 2,
  chargeId: "00000000-0000-4000-8000-000000c10002",
  description: "Matrícula 2026",
  unitPrice: HNL("500.00"),
  taxRatePercent: null,
  taxAmount: HNL("0.00"),
  lineTotal: HNL("450.00"),
  uncreditedTotal: HNL("300.00"),
});
const invoice = (override = {}) => invoiceBody({ id: ID, number: NUMBER, lines: [taxed, exempt], ...override });
const posts = () => requests().filter((sent) => sent.method === "POST" && sent.path === NOTES);
const keyOf = (sent: { headers: Headers } | undefined) => sent?.headers.get("Idempotency-Key") ?? "";
const note = (override = {}) => creditNoteBody({ id: NOTE_ID, originalInvoiceId: ID, originalInvoiceNumber: NUMBER, ...override });

async function open(first = invoice(), permissions?: readonly string[]) {
  route("get", INVOICE, invoiceRecord(first));
  const rendered = renderFeature(invoicingFeature, PATH, permissions === undefined ? {} : { permissions });
  await screen.findByRole("heading", { level: 2, name: NUMBER }, TIMEOUT);
  return rendered;
}

async function openForm(user: ReturnType<typeof userEvent.setup>) {
  await user.click(await screen.findByRole("button", { name: "Emitir nota de crédito" }, TIMEOUT));
  return screen.findByRole("dialog", { name: "Emitir una nota de crédito" }, TIMEOUT);
}

const amountField = (dialog: HTMLElement, line: number) => within(dialog).getByRole("textbox", { name: new RegExp(`^Importe a acreditar de la línea ${String(line)}:`) });

async function fill(user: ReturnType<typeof userEvent.setup>, dialog: HTMLElement, amounts: Readonly<Record<number, string>>, reason = "amount_error") {
  for (const [line, amount] of Object.entries(amounts)) {
    await user.click(amountField(dialog, Number(line)));
    await user.paste(amount);
  }
  await user.selectOptions(within(dialog).getByRole("combobox", { name: /^Motivo/ }), reason);
}

/** Goes through the first step with a valid form and reaches the confirmation. */
async function toConfirmation(user: ReturnType<typeof userEvent.setup>, amounts: Readonly<Record<number, string>> = { 1: "100.00" }) {
  const dialog = await openForm(user);
  await fill(user, dialog, amounts);
  await user.click(within(dialog).getByRole("button", { name: "Revisar la nota de crédito" }));
  return screen.findByRole("dialog", { name: "Confirmar la nota de crédito" }, TIMEOUT);
}

describe("who is offered the credit note", () => {
  it("offers «Emitir nota de crédito» to a session with invoicing:void on an issued invoice", async () => {
    await open();

    expect(screen.getByRole("button", { name: "Emitir nota de crédito" })).toBeInTheDocument();
  });

  it("offers it on an already credited invoice that still has something left on a line", async () => {
    await open(invoice({ status: "credited" }));

    expect(screen.getByRole("button", { name: "Emitir nota de crédito" })).toBeInTheDocument();
  });

  it("offers nothing without invoicing:void", async () => {
    await open(invoice(), without("invoicing:void"));

    expect(screen.queryByRole("button", { name: "Emitir nota de crédito" })).not.toBeInTheDocument();
  });

  it("offers nothing on a voided invoice or when every line is credited", async () => {
    await open(invoice({ status: "voided" }));
    expect(screen.queryByRole("button", { name: "Emitir nota de crédito" })).not.toBeInTheDocument();
  });

  it("offers nothing when every line is already credited", async () => {
    await open(invoice({ status: "credited", lines: [{ ...taxed, uncreditedTotal: HNL("0.00") }] }));

    expect(screen.queryByRole("button", { name: "Emitir nota de crédito" })).not.toBeInTheDocument();
  });
});

describe("what the invoice shows of its credit notes", () => {
  it("shows what is left to credit of each line, as the server sent it", async () => {
    await open();

    const lines = screen.getByRole("table", { name: "Líneas de la factura" });
    expect(within(lines).getByRole("columnheader", { name: "Por acreditar" })).toBeInTheDocument();
    expect(within(within(lines).getByRole("row", { name: /Matrícula 2026/ })).getAllByText(/300\.00/).length).toBeGreaterThan(0);
  });

  it("lists its credit notes with the number as a link to the note, the reason and the total, and opens one", async () => {
    const user = userEvent.setup();
    const { router } = await open(invoice({ status: "credited", creditNotes: [creditNoteSummary({ id: NOTE_ID, number: "001-002-03-00000004", reason: "payment_refund", grandTotal: HNL("230.00") })] }));

    const list = screen.getByRole("table", { name: "Notas de crédito de la factura" });
    const row = within(within(list).getByRole("row", { name: /001-002-03-00000004/ }));
    expect(row.getByText("Devolución del pago")).toBeInTheDocument();
    expect(row.getAllByText(/230\.00/).length).toBeGreaterThan(0);
    await user.click(within(list).getByRole("link", { name: "Ver la nota de crédito 001-002-03-00000004" }));

    await waitFor(() => {
      expect(router.state.location.pathname).toBe(`/invoicing/credit-notes/${NOTE_ID}`);
    }, TIMEOUT);
  });

  it("says that the invoice has no credit notes, and also when the server did not send the list", async () => {
    await open(invoice({ creditNotes: undefined }));

    expect(screen.getByText("Esta factura no tiene notas de crédito")).toBeInTheDocument();
  });
});

describe("the first step: the amounts and the reason", () => {
  it("shows each line with what is left to credit of it and offers to take it all, copying the text with no arithmetic", async () => {
    const user = userEvent.setup();
    await open();
    const dialog = await openForm(user);

    expect(within(dialog).getByText(/Importe a acreditar de la línea 2: Matrícula 2026/)).toBeInTheDocument();
    await user.click(within(dialog).getByRole("button", { name: "Acreditar todo lo pendiente de la línea 2" }));

    expect(amountField(dialog, 2)).toHaveValue("300.00");
  });

  it("refuses an amount above what is left of that line, names the line, and sends nothing", async () => {
    const user = userEvent.setup();
    await open();
    const dialog = await openForm(user);
    await fill(user, dialog, { 1: "50.00", 2: "300.01" });

    await user.click(within(dialog).getByRole("button", { name: "Revisar la nota de crédito" }));

    expect((await within(dialog).findAllByText("El importe supera lo que le queda por acreditar a esta línea.")).length).toBeGreaterThan(0);
    expect(amountField(dialog, 2)).toHaveAttribute("aria-invalid", "true");
    expect(amountField(dialog, 1)).not.toHaveAttribute("aria-invalid", "true");
    expect(screen.queryByRole("dialog", { name: "Confirmar la nota de crédito" })).not.toBeInTheDocument();
    expect(posts()).toHaveLength(0);
  });

  it("accepts exactly what is left of the line", async () => {
    const user = userEvent.setup();
    await open();

    const confirmation = await toConfirmation(user, { 2: "300.00" });

    expect(confirmation).toBeInTheDocument();
  });

  it("refuses a form where no line is credited", async () => {
    const user = userEvent.setup();
    await open();
    const dialog = await openForm(user);
    await user.selectOptions(within(dialog).getByRole("combobox", { name: /^Motivo/ }), "amount_error");

    await user.click(within(dialog).getByRole("button", { name: "Revisar la nota de crédito" }));

    expect((await within(dialog).findAllByText("Escriba el importe que se acredita en al menos una línea.")).length).toBeGreaterThan(0);
  });

  it("refuses an amount that is not a positive amount, and a missing reason", async () => {
    const user = userEvent.setup();
    await open();
    const dialog = await openForm(user);
    await user.click(amountField(dialog, 1));
    await user.paste("0.00");

    await user.click(within(dialog).getByRole("button", { name: "Revisar la nota de crédito" }));

    await waitFor(() => {
      expect(amountField(dialog, 1)).toHaveAttribute("aria-invalid", "true");
    });
    expect(within(dialog).getByRole("combobox", { name: /^Motivo/ })).toHaveAttribute("aria-invalid", "true");
  });

  it("asks for the explanation when the reason is Otro", async () => {
    const user = userEvent.setup();
    await open();
    const dialog = await openForm(user);
    await fill(user, dialog, { 1: "10.00" }, "other");

    await user.click(within(dialog).getByRole("button", { name: "Revisar la nota de crédito" }));

    expect(within(dialog).getByRole("textbox", { name: /^Explicación/ })).toHaveAttribute("aria-invalid", "true");
    expect(screen.queryByRole("dialog", { name: "Confirmar la nota de crédito" })).not.toBeInTheDocument();
  });

  it("offers the five reasons of the catalog", async () => {
    const user = userEvent.setup();
    await open();
    const dialog = await openForm(user);

    const options = within(within(dialog).getByRole("combobox", { name: /^Motivo/ })).getAllByRole("option").map((option) => option.textContent);

    expect(options).toEqual(["Elija un motivo", "Error en el monto", "Error en el concepto", "Beca o descuento posterior", "Devolución del pago", "Otro (con explicación)"]);
  });
});

describe("the second step and the issuance", () => {
  it("restates the invoice, the credited lines and the reason, says that it cannot be undone, and sends nothing by opening", async () => {
    const user = userEvent.setup();
    await open();

    const confirmation = await toConfirmation(user, { 1: "100.00", 2: "25.50" });

    expect(within(confirmation).getByText(NUMBER)).toBeInTheDocument();
    expect(within(confirmation).getByText("Error en el monto")).toBeInTheDocument();
    expect(within(confirmation).getByText(/Línea 1: Mensualidad 2026-11/)).toBeInTheDocument();
    expect(within(confirmation).getAllByText(/100\.00/).length).toBeGreaterThan(0);
    expect(within(confirmation).getAllByText(/25\.50/).length).toBeGreaterThan(0);
    expect(within(confirmation).getByText(/no se puede editar, borrar ni reemplazar/)).toBeInTheDocument();
    expect(within(confirmation).getByText(/provisionales hasta que el contador los valide/)).toBeInTheDocument();
    expect(posts()).toHaveLength(0);
  });

  it("goes back to the first step with what was typed", async () => {
    const user = userEvent.setup();
    await open();
    const confirmation = await toConfirmation(user, { 1: "100.00" });

    await user.click(within(confirmation).getByRole("button", { name: "Volver a editar" }));

    const dialog = await screen.findByRole("dialog", { name: "Emitir una nota de crédito" });
    expect(amountField(dialog, 1)).toHaveValue("100.00");
    expect(within(dialog).getByRole("combobox", { name: /^Motivo/ })).toHaveValue("amount_error");
  });

  it("sends one request with the lines as text, the reason and one Idempotency-Key, however many times it is pressed, and goes to the note with its notice", async () => {
    const user = userEvent.setup();
    const { router } = await open();
    route("post", NOTES, creditNoteRecord(note(), 201));
    route("get", `/api/v1/invoicing/credit-notes/${NOTE_ID}`, creditNoteRecord(note()));
    const confirmation = await toConfirmation(user, { 1: "100.00", 2: "25.5" });

    await user.dblClick(within(confirmation).getByRole("button", { name: "Emitir nota de crédito" }));

    await waitFor(() => {
      expect(router.state.location.pathname).toBe(`/invoicing/credit-notes/${NOTE_ID}`);
    }, TIMEOUT);
    expect(posts()).toHaveLength(1);
    expect(JSON.parse(posts()[0]?.body ?? "{}")).toEqual({
      lines: [
        { lineNumber: 1, amount: { amount: "100.00", currency: "HNL" } },
        { lineNumber: 2, amount: { amount: "25.5", currency: "HNL" } },
      ],
      reason: "amount_error",
      reasonText: null,
    });
    expect(keyOf(posts()[0])).toMatch(/^[0-9a-f-]{36}$/);
    expect(await screen.findByText(/Se emitió la nota de crédito 001-002-03-00000001\./, {}, TIMEOUT)).toBeInTheDocument();
  });

  it("reads the invoice, the payments and the statements again when the server confirms", async () => {
    const user = userEvent.setup();
    const { queryClient } = await open();
    route("post", NOTES, creditNoteRecord(note(), 201));
    route("get", `/api/v1/invoicing/credit-notes/${NOTE_ID}`, creditNoteRecord(note()));
    const confirmation = await toConfirmation(user);

    await user.click(within(confirmation).getByRole("button", { name: "Emitir nota de crédito" }));

    await waitFor(() => {
      expect(posts()).toHaveLength(1);
    }, TIMEOUT);
    await waitFor(() => {
      expect(requests().filter((sent) => sent.method === "GET" && sent.path === INVOICE).length).toBeGreaterThan(1);
    }, TIMEOUT);
    expect(queryClient.isMutating()).toBe(0);
  });

  it("keeps the same Idempotency-Key while the outcome is unknown, so a retry never takes a second number, and also after going back to edit and confirming the same request", async () => {
    const user = userEvent.setup();
    await open();
    route("post", NOTES, "network-error", problem("internal-error", 500), problem("internal-error", 500));
    const confirmation = await toConfirmation(user);

    await user.click(within(confirmation).getByRole("button", { name: "Emitir nota de crédito" }));
    await waitFor(() => {
      expect(posts()).toHaveLength(1);
    }, TIMEOUT);
    await within(confirmation).findByRole("alert", {}, TIMEOUT);
    await user.click(within(confirmation).getByRole("button", { name: "Emitir nota de crédito" }));
    await waitFor(() => {
      expect(posts()).toHaveLength(2);
    }, TIMEOUT);
    await user.click(await screen.findByRole("button", { name: "Volver a editar" }));
    const dialog = await screen.findByRole("dialog", { name: "Emitir una nota de crédito" });
    await user.click(within(dialog).getByRole("button", { name: "Revisar la nota de crédito" }));
    await user.click(await screen.findByRole("button", { name: "Emitir nota de crédito" }, TIMEOUT));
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
    route("post", NOTES, problem("credit-note-same-actor", 403));
    const confirmation = await toConfirmation(user);

    await user.click(within(confirmation).getByRole("button", { name: "Emitir nota de crédito" }));
    await within(confirmation).findByRole("alert", {}, TIMEOUT);
    await user.click(within(confirmation).getByRole("button", { name: "Emitir nota de crédito" }));
    await waitFor(() => {
      expect(posts()).toHaveLength(2);
    }, TIMEOUT);

    expect(keyOf(posts()[1])).not.toBe(keyOf(posts()[0]));
  });

  it("makes a new Idempotency-Key when what is sent changed", async () => {
    const user = userEvent.setup();
    await open();
    route("post", NOTES, "network-error");
    const confirmation = await toConfirmation(user, { 1: "100.00" });
    await user.click(within(confirmation).getByRole("button", { name: "Emitir nota de crédito" }));
    await waitFor(() => {
      expect(posts()).toHaveLength(1);
    }, TIMEOUT);
    await within(confirmation).findByRole("alert", {}, TIMEOUT);
    await user.click(within(confirmation).getByRole("button", { name: "Volver a editar" }));
    const dialog = await screen.findByRole("dialog", { name: "Emitir una nota de crédito" });
    await user.clear(amountField(dialog, 1));
    await user.click(amountField(dialog, 1));
    await user.paste("90.00");
    await user.click(within(dialog).getByRole("button", { name: "Revisar la nota de crédito" }));
    await user.click(await screen.findByRole("button", { name: "Emitir nota de crédito" }, TIMEOUT));
    await waitFor(() => {
      expect(posts()).toHaveLength(2);
    }, TIMEOUT);

    expect(keyOf(posts()[1])).not.toBe(keyOf(posts()[0]));
  });

  it("sends nothing when the person cancels the confirmation", async () => {
    const user = userEvent.setup();
    await open();
    const confirmation = await toConfirmation(user);

    await user.click(within(confirmation).getByRole("button", { name: "Cancelar" }));

    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(posts()).toHaveLength(0);
  });
});

describe("every refusal of the server is told in the dialog", () => {
  it.each([
    ["credit-note-exceeds-uncredited", 422, /acredita más de lo que le queda por acreditar/],
    ["credit-note-reason-required", 422, /necesita una explicación escrita/],
    ["credit-note-same-actor", 403, /Quien emitió la factura no puede emitir su nota de crédito/],
    ["credit-note-invoice-voided", 409, /La factura está anulada/],
    ["credit-note-exceeds-charge-posting", 409, /más de lo que el libro mayor registró/],
    ["credit-note-students-differ", 409, /cargo de otro estudiante/],
    ["no-active-cai-range", 409, /rango CAI activo de notas de crédito/],
    ["invalid-fiscal-document", 422, /no son válidos para un documento fiscal/],
    ["idempotency-payload-mismatch", 422, /ya se había usado para otra solicitud/],
    ["forbidden", 403, /No tiene permiso para realizar esta acción/],
  ] as const)("tells %s with its own message, the trace id and keeps the dialog open", async (code, status, message) => {
    const user = userEvent.setup();
    await open();
    route("post", NOTES, problem(code, status, { traceId: "01J8Z4K2QF9P0X" }));
    const confirmation = await toConfirmation(user);

    await user.click(within(confirmation).getByRole("button", { name: "Emitir nota de crédito" }));

    expect(await within(confirmation).findByText(message, { exact: false }, TIMEOUT)).toBeInTheDocument();
    expect(within(confirmation).getByText(/Identificador para soporte: 01J8Z4K2QF9P0X/)).toBeInTheDocument();
    expect(screen.getByRole("dialog", { name: "Confirmar la nota de crédito" })).toBeInTheDocument();
  });

  it("reads the invoice again when the line no longer has what the screen assumed", async () => {
    const user = userEvent.setup();
    await open();
    route("post", NOTES, problem("credit-note-exceeds-uncredited", 422));
    const confirmation = await toConfirmation(user);
    const before = requests().filter((sent) => sent.method === "GET" && sent.path === INVOICE).length;

    await user.click(within(confirmation).getByRole("button", { name: "Emitir nota de crédito" }));

    await waitFor(() => {
      expect(requests().filter((sent) => sent.method === "GET" && sent.path === INVOICE).length).toBeGreaterThan(before);
    }, TIMEOUT);
  });
});
