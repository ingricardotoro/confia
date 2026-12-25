import {
  InvoiceVoidRequestPageResponse,
  InvoiceVoidRequestResponse,
  type InvoiceVoidRequestPageResponseOutput,
  type InvoiceVoidRequestResponseOutput,
  type RequestInvoiceVoidRequest,
} from "@confia/contracts/admin";
import { request, type ApiResult } from "./http.ts";
import { resourceClient, type PageParams } from "./resource-client.ts";

/**
 * The operations of the void of an invoice (invoicing-invoice-voids cut), below `/api/v1/invoicing`. A request to void an issued invoice is born pending;
 * another person with `invoicing:void`, who is neither who issued the invoice nor who asked, approves it (the invoice then becomes voided, in the same
 * transaction, and nothing is posted to the ledger) or rejects it. The request is a record of the person's words and the two decisions change what the
 * fiscal documents say, so each of the three writes carries the `Idempotency-Key` of the person's intent: the same key and the same request answer the
 * same result, whatever the number of tries. Nothing here knows an amount: an invoice void moves no money.
 */
const BASE = "/api/v1/invoicing";
const { list } = resourceClient(BASE);

export type InvoiceVoidRequest = InvoiceVoidRequestResponseOutput;
export type InvoiceVoidRequestPage = InvoiceVoidRequestPageResponseOutput;
export type InvoiceVoidStatus = InvoiceVoidRequest["status"];

export interface InvoiceVoidListParams extends PageParams {
  /** The status the server derives (a request nobody decided is `EXPIRED` after 72 hours). */
  readonly status?: InvoiceVoidStatus | undefined;
  readonly invoiceId?: string | undefined;
}

const bearer = (token: string): Readonly<Record<string, string>> => ({ Authorization: `Bearer ${token}` });
const keyed = (token: string, idempotencyKey: string): Readonly<Record<string, string>> => ({ ...bearer(token), "Idempotency-Key": idempotencyKey });
const requestPath = (id: string): string => `${BASE}/void-requests/${encodeURIComponent(id)}`;

/** One page of requests, as the server pages, filters and orders it (newest first when no `sort` is sent). A cashier is shown only those of its own payments. */
export const listInvoiceVoidRequests = (token: string, params: InvoiceVoidListParams): Promise<ApiResult<InvoiceVoidRequestPage>> =>
  list("void-requests", InvoiceVoidRequestPageResponse, token, params);

/** One request with its derived status and its decision, when it has one. */
export const getInvoiceVoidRequest = (token: string, id: string): Promise<ApiResult<InvoiceVoidRequest>> =>
  request({ method: "GET", path: requestPath(id), headers: bearer(token), schema: InvoiceVoidRequestResponse });

/** Asks to void an issued invoice: the server answers `201` with the pending request. Nothing changes until another person approves it. */
export const requestInvoiceVoid = (token: string, invoiceId: string, body: RequestInvoiceVoidRequest, idempotencyKey: string): Promise<ApiResult<InvoiceVoidRequest>> =>
  request({
    method: "POST",
    path: `${BASE}/invoices/${encodeURIComponent(invoiceId)}/void-requests`,
    headers: keyed(token, idempotencyKey),
    body,
    schema: InvoiceVoidRequestResponse,
  });

/** Approves a pending request, which makes the invoice voided. It takes no body. */
export const approveInvoiceVoid = (token: string, id: string, idempotencyKey: string): Promise<ApiResult<InvoiceVoidRequest>> =>
  request({ method: "POST", path: `${requestPath(id)}/approval`, headers: keyed(token, idempotencyKey), schema: InvoiceVoidRequestResponse });

/** Rejects a pending request: the invoice stays issued. It takes no body. */
export const rejectInvoiceVoid = (token: string, id: string, idempotencyKey: string): Promise<ApiResult<InvoiceVoidRequest>> =>
  request({ method: "POST", path: `${requestPath(id)}/rejection`, headers: keyed(token, idempotencyKey), schema: InvoiceVoidRequestResponse });
