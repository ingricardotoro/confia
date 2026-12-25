import {
  CreditNoteResponse,
  InvoicePageResponse,
  InvoiceResponse,
  InvoiceSummaryResponse,
  InvoiceVoidRequestPageResponse,
  InvoiceVoidRequestResponse,
  type CreditNoteResponseOutput,
  type InvoiceResponseOutput,
  type InvoiceSummaryResponseOutput,
  type InvoiceVoidRequestResponseOutput,
} from "@confia/contracts/admin";
import type { ContractResponse } from "../../test/contract-responses.ts";

/**
 * The invoices the tests, and the simulated API, answer with (invoicing-invoice-issuance cut). Like every builder of `src/test/contract-responses.ts`,
 * each one checks its body against the generated contract before returning it, so a contract that moves breaks the test that uses it. The amounts
 * are written as the server sends them, already rounded to two decimals; nothing here adds, rounds or splits one. The CAI, the RTN of the issuer
 * and the names are fictitious, and the receiver has no RTN in the answer by contract.
 */
const JSON_TYPE = "application/json";
const STAMP = "2026-11-20T15:30:00Z";
const HNL = (amount: string) => ({ amount, currency: "HNL" as const });

export class InvoiceContractViolation extends Error {
  constructor(responseName: string, fields: readonly string[]) {
    super(`${responseName} breaks the contract at: ${fields.length === 0 ? "(root)" : fields.join(", ")}`);
    this.name = "InvoiceContractViolation";
  }
}

interface Schema<T> {
  safeParse(input: unknown):
    | { readonly success: true; readonly data: T }
    | { readonly success: false; readonly error: { readonly issues: readonly { readonly path: readonly PropertyKey[] }[] } };
}

function checked<T>(name: string, schema: Schema<T>, body: unknown): T {
  const parsed = schema.safeParse(body);
  if (parsed.success) return parsed.data;
  throw new InvoiceContractViolation(
    name,
    parsed.error.issues.map((issue) => issue.path.map(String).join(".")).filter((path) => path !== ""),
  );
}

export type InvoiceLineBody = InvoiceResponseOutput["lines"][number];

/** A taxed line of the tests: one monthly fee, the whole charge applied, with 15 % tax. */
export function invoiceLine(override: Partial<InvoiceLineBody> = {}): InvoiceLineBody {
  return {
    chargeId: "00000000-0000-4000-8000-000000c10001",
    lineNumber: 1,
    description: "Mensualidad 2026-11",
    quantity: 1,
    unitPrice: HNL("1000.00"),
    discountAmount: HNL("0.00"),
    taxRatePercent: "15.0000",
    taxAmount: HNL("150.00"),
    lineTotal: HNL("1150.00"),
    uncreditedTotal: HNL("1150.00"),
    ...override,
  };
}

/** An invoice as the server answers it, with one taxed line, issued by a fictitious institution. */
export function invoiceBody(override: Partial<InvoiceResponseOutput> = {}): InvoiceResponseOutput {
  return checked("InvoiceResponse", InvoiceResponse, {
    id: crypto.randomUUID(),
    number: "001-002-01-00000001",
    establishmentCode: "001",
    emissionPointCode: "002",
    typeCode: "01",
    sequenceNumber: 1,
    documentType: "invoice",
    status: "issued",
    caiRangeId: "00000000-0000-4000-8000-0000000b0002",
    cai: "G7H8J9-K1L2M3",
    authorizedFrom: 1,
    authorizedTo: 1000,
    issuanceDeadline: "2027-03-31",
    issuedAt: STAMP,
    issuedBy: "00000000-0000-4000-8000-0000000000a1",
    paymentId: "00000000-0000-4000-8000-0000000d0001",
    issuer: { name: "Colegio Ejemplo", rtn: "08011999000001", address: "Barrio Ejemplo, Tegucigalpa" },
    receiverName: "Rosa Elena Ejemplo Discua",
    receiverHasRtn: false,
    lines: [invoiceLine()],
    subtotal: HNL("1000.00"),
    discountTotal: HNL("0.00"),
    taxTotal: HNL("150.00"),
    grandTotal: HNL("1150.00"),
    contentHash: "a3f1c0de9b7a4d5e8f60123456789abcdef0123456789abcdef0123456789abc",
    ...override,
  });
}

export function invoiceSummary(override: Partial<InvoiceSummaryResponseOutput> = {}): InvoiceSummaryResponseOutput {
  return checked("InvoiceSummaryResponse", InvoiceSummaryResponse, {
    id: crypto.randomUUID(),
    number: "001-002-01-00000001",
    status: "issued",
    issuedAt: STAMP,
    paymentId: "00000000-0000-4000-8000-0000000d0001",
    receiverName: "Rosa Elena Ejemplo Discua",
    grandTotal: HNL("1150.00"),
    ...override,
  });
}

/** The invoice a read (200) or an issuance (201) answers with. */
export function invoiceRecord(row: unknown, status: 200 | 201 = 200): ContractResponse {
  return { status, body: checked("Invoice record", InvoiceResponse, row), contentType: JSON_TYPE };
}

export function invoicePage(
  items: readonly unknown[],
  paging: { readonly page?: number; readonly size?: number; readonly total?: number } = {},
): ContractResponse {
  const body = checked("Invoices page", InvoicePageResponse, { items, page: paging.page ?? 0, size: paging.size ?? 1, total: paging.total ?? items.length });
  return { status: 200, body, contentType: JSON_TYPE };
}

export type CreditNoteLineBody = CreditNoteResponseOutput["lines"][number];
export type CreditNoteSummaryBody = NonNullable<InvoiceResponseOutput["creditNotes"]>[number];

/** A line of a credit note: the whole first line of the invoice of the tests, credited. */
export function creditNoteLine(override: Partial<CreditNoteLineBody> = {}): CreditNoteLineBody {
  return {
    lineNumber: 1,
    originalLineNumber: 1,
    chargeId: "00000000-0000-4000-8000-000000c10001",
    description: "Mensualidad 2026-11",
    quantity: 1,
    unitPrice: HNL("1000.00"),
    discountAmount: HNL("0.00"),
    taxRatePercent: "15.0000",
    taxAmount: HNL("150.00"),
    lineTotal: HNL("1150.00"),
    ...override,
  };
}

/** A credit note as the server answers it: one line, the whole of the first line of the invoice of the tests, issued by a fictitious institution. */
export function creditNoteBody(override: Partial<CreditNoteResponseOutput> = {}): CreditNoteResponseOutput {
  return checked("CreditNoteResponse", CreditNoteResponse, {
    id: crypto.randomUUID(),
    number: "001-002-03-00000001",
    establishmentCode: "001",
    emissionPointCode: "002",
    typeCode: "03",
    sequenceNumber: 1,
    documentType: "credit_note",
    status: "issued",
    caiRangeId: "00000000-0000-4000-8000-0000000b0007",
    cai: "C3D4E5-F6A7B8",
    authorizedFrom: 1,
    authorizedTo: 500,
    issuanceDeadline: "2027-03-31",
    issuedAt: STAMP,
    issuedBy: "00000000-0000-4000-8000-0000000000a2",
    originalInvoiceId: "00000000-0000-4000-8000-0000000e0001",
    originalInvoiceNumber: "001-002-01-00000007",
    paymentId: "00000000-0000-4000-8000-0000000d0001",
    reason: "amount_error",
    reasonText: null,
    issuer: { name: "Colegio Ejemplo", rtn: "08011999000001", address: "Barrio Ejemplo, Tegucigalpa" },
    receiverName: "Rosa Elena Ejemplo Discua",
    receiverHasRtn: false,
    lines: [creditNoteLine()],
    subtotal: HNL("1000.00"),
    discountTotal: HNL("0.00"),
    taxTotal: HNL("150.00"),
    grandTotal: HNL("1150.00"),
    contentHash: "b4f1c0de9b7a4d5e8f60123456789abcdef0123456789abcdef0123456789abd",
    ...override,
  });
}

/** What the invoice lists of one of its credit notes. */
export function creditNoteSummary(override: Partial<CreditNoteSummaryBody> = {}): CreditNoteSummaryBody {
  return {
    id: crypto.randomUUID(),
    number: "001-002-03-00000001",
    issuedAt: STAMP,
    reason: "amount_error",
    grandTotal: HNL("1150.00"),
    ...override,
  };
}

/** The credit note a read (200) or an issuance (201) answers with. */
export function creditNoteRecord(row: unknown, status: 200 | 201 = 200): ContractResponse {
  return { status, body: checked("Credit note record", CreditNoteResponse, row), contentType: JSON_TYPE };
}

export type InvoiceVoidRequestBody = InvoiceVoidRequestResponseOutput;

/**
 * A request to void an invoice as the server answers it (invoicing-invoice-voids cut): pending, asked by an account that is neither the one that issued the
 * invoice of the tests nor the usual session, with a reason of the provisional catalog and its text. Whoever builds a decided one passes its `decision`.
 */
export function invoiceVoidRequestBody(override: Partial<InvoiceVoidRequestBody> = {}): InvoiceVoidRequestBody {
  return checked("InvoiceVoidRequestResponse", InvoiceVoidRequestResponse, {
    id: crypto.randomUUID(),
    invoiceId: "00000000-0000-4000-8000-0000000e0001",
    invoiceNumber: "001-002-01-00000007",
    paymentId: "00000000-0000-4000-8000-0000000d0001",
    issuedBy: "00000000-0000-4000-8000-0000000000a1",
    reason: "issued_in_error",
    reasonText: "La factura se emitió con el receptor equivocado",
    requestedBy: "00000000-0000-4000-8000-0000000000a3",
    requestedAt: STAMP,
    expiresAt: "2026-11-23T15:30:00Z",
    status: "PENDING",
    ...override,
  });
}

/** A request to void as it is when it was approved or rejected by the account that decided it. */
export function decidedVoidRequestBody(outcome: "APPROVED" | "REJECTED", override: Partial<InvoiceVoidRequestBody> = {}): InvoiceVoidRequestBody {
  return invoiceVoidRequestBody({
    status: outcome,
    decision: { outcome, decidedBy: "00000000-0000-4000-8000-0000000000a2", decidedAt: "2026-11-20T16:00:00Z" },
    ...override,
  });
}

/** The request a read (200) or a write (201 for the request, 200 for the decision) answers with. */
export function invoiceVoidRecord(row: unknown, status: 200 | 201 = 200): ContractResponse {
  return { status, body: checked("Invoice void request record", InvoiceVoidRequestResponse, row), contentType: JSON_TYPE };
}

export function invoiceVoidPage(
  items: readonly unknown[],
  paging: { readonly page?: number; readonly size?: number; readonly total?: number } = {},
): ContractResponse {
  const body = checked("Invoice void requests page", InvoiceVoidRequestPageResponse, {
    items,
    page: paging.page ?? 0,
    size: paging.size ?? 25,
    total: paging.total ?? items.length,
  });
  return { status: 200, body, contentType: JSON_TYPE };
}
