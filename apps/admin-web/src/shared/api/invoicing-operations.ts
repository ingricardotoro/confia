import {
  CaiRangePageResponse,
  CaiRangeResponse,
  CreditNoteResponse,
  InvoicePageResponse,
  InvoiceResponse,
  type CaiRangePageResponseOutput,
  type CaiRangeResponseOutput,
  type CreditNoteResponseOutput,
  type IssueCreditNoteRequest,
  type InvoicePageResponseOutput,
  type InvoiceResponseOutput,
  type IssueInvoiceRequest,
  type RegisterCaiRangeRequest,
  type SuspendCaiRangeRequest,
} from "@confia/contracts/admin";
import { request, type ApiResult } from "./http.ts";
import { resourceClient, type PageParams } from "./resource-client.ts";

/**
 * The operations of `/api/v1/invoicing/cai-ranges` (invoicing-cai-ranges cut) and of `/api/v1/invoicing/invoices` (invoicing-invoice-issuance
 * cut). Each takes the access token as a parameter: this module knows no session. A CAI range is fiscal configuration and books nothing in
 * the ledger, so none of its operations sends an `Idempotency-Key`: repeating a registration, an activation or a suspension is refused by the
 * overlap or by the state of the range. Issuing an invoice takes a correlative that is never given back, so it does carry the `Idempotency-Key`
 * of the person's intent. Every amount of an invoice is the server's, as `{ amount, currency }` strings: nothing here, or after it, adds, rounds
 * or converts one, and the RTN of the receiver is never in the answer. The consumption, the days remaining and the alert level are the server's: nothing here computes them. Paging, order and
 * the status filter are the server's too, and travel as query parameters.
 */
const BASE = "/api/v1/invoicing";
const { list } = resourceClient(BASE);

export type { PageParams };

export type CaiRange = CaiRangeResponseOutput;
export type CaiRangePage = CaiRangePageResponseOutput;
export type CaiRangeStatus = CaiRange["status"];
export type CaiDocumentType = CaiRange["documentType"];
export type CaiAlertLevel = CaiRange["consumption"]["alertLevel"];

export interface CaiRangeListParams extends PageParams {
  /** The status the range shows (an overdue pending or active range shows `expired`). */
  readonly status?: CaiRangeStatus | undefined;
}

const rangePath = (id: string): string => `${BASE}/cai-ranges/${encodeURIComponent(id)}`;
const bearer = (token: string): Readonly<Record<string, string>> => ({ Authorization: `Bearer ${token}` });

export const listCaiRanges = (token: string, params: CaiRangeListParams): Promise<ApiResult<CaiRangePage>> =>
  list("cai-ranges", CaiRangePageResponse, token, params);

export const getCaiRange = (token: string, id: string): Promise<ApiResult<CaiRange>> =>
  request({ method: "GET", path: rangePath(id), headers: bearer(token), schema: CaiRangeResponse });

/** Registers what the SAR authorized. The range is born pending: another person activates it. */
export const registerCaiRange = (token: string, body: RegisterCaiRangeRequest): Promise<ApiResult<CaiRange>> =>
  request({ method: "POST", path: `${BASE}/cai-ranges`, headers: bearer(token), body, schema: CaiRangeResponse });

/** Activates a pending range. It takes no body, and the server refuses the person who registered it. */
export const activateCaiRange = (token: string, id: string): Promise<ApiResult<CaiRange>> =>
  request({ method: "POST", path: `${rangePath(id)}/activation`, headers: bearer(token), schema: CaiRangeResponse });

/** Suspends a pending or an active range, with the reason. There is no reactivation. */
export const suspendCaiRange = (token: string, id: string, body: SuspendCaiRangeRequest): Promise<ApiResult<CaiRange>> =>
  request({ method: "POST", path: `${rangePath(id)}/suspension`, headers: bearer(token), body, schema: CaiRangeResponse });

export type Invoice = InvoiceResponseOutput;
export type InvoicePage = InvoicePageResponseOutput;
export type InvoiceStatus = Invoice["status"];

export interface InvoiceListParams extends PageParams {
  /** Only the invoice of this payment (a payment has at most one). */
  readonly paymentId?: string | undefined;
}

const invoicePath = (id: string): string => `${BASE}/invoices/${encodeURIComponent(id)}`;

/** One page of invoices, as the server pages them (newest issued first when no order is asked). The cashier is shown only the invoices of the payments it registered. */
export const listInvoices = (token: string, params: InvoiceListParams): Promise<ApiResult<InvoicePage>> =>
  list("invoices", InvoicePageResponse, token, params);

/** One invoice with its lines, issuer, receiver (without the RTN), totals, CAI and content hash. */
export const getInvoice = (token: string, id: string): Promise<ApiResult<Invoice>> =>
  request({ method: "GET", path: invoicePath(id), headers: bearer(token), schema: InvoiceResponse });

/**
 * Issues the invoice of a confirmed payment with the next correlative of the active CAI range of the establishment and emission point. The
 * `Idempotency-Key` is the person's intent: the same key and the same request answer the invoice that exists, never a second one.
 */
export const issueInvoice = (token: string, body: IssueInvoiceRequest, idempotencyKey: string): Promise<ApiResult<Invoice>> =>
  request({ method: "POST", path: `${BASE}/invoices`, headers: { ...bearer(token), "Idempotency-Key": idempotencyKey }, body, schema: InvoiceResponse });

export type CreditNote = CreditNoteResponseOutput;

const creditNotePath = (id: string): string => `${BASE}/credit-notes/${encodeURIComponent(id)}`;

/** One credit note with its lines, the invoice it corrects, its reason, issuer, totals, CAI and content hash. */
export const getCreditNote = (token: string, id: string): Promise<ApiResult<CreditNote>> =>
  request({ method: "GET", path: creditNotePath(id), headers: bearer(token), schema: CreditNoteResponse });

/**
 * Issues a credit note of an invoice, line by line. It takes a correlative that is never given back and moves the ledger, so it carries the
 * `Idempotency-Key` of the person's intent: the same key and the same request answer the note that exists, never a second one. The amounts are the
 * ones the person typed, as text; the totals of the note come back from the server.
 */
export const issueCreditNote = (token: string, invoiceId: string, body: IssueCreditNoteRequest, idempotencyKey: string): Promise<ApiResult<CreditNote>> =>
  request({
    method: "POST",
    path: `${invoicePath(invoiceId)}/credit-notes`,
    headers: { ...bearer(token), "Idempotency-Key": idempotencyKey },
    body,
    schema: CreditNoteResponse,
  });
