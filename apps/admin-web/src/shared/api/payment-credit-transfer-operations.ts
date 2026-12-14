import {
  CreditSiblings,
  CreditTransfer,
  CreditTransferPage,
  type CreditSiblingOutput,
  type CreditSiblingsOutput,
  type CreditTransferOutput,
  type CreditTransferPageOutput,
  type CreditTransferReasonBody,
  type CreditTransferRequestBody,
} from "@confia/contracts/admin";
import { lenient } from "./charges-operations.ts";
import { request, type ApiResult } from "./http.ts";
import { resourceClient, type PageParams } from "./resource-client.ts";

/**
 * The operations of the transfer of the credit of a student to a sibling (payments-credit-transfer cut), below `/api/v1/payments/credit-transfers`. A person
 * with `payments:void` asks to move an amount of the credit of a student to the open charges of a sibling (a student who shares a guardian); another person
 * with `payments:approve` approves it (the server then posts the `CREDIT_TRANSFER` in the ledger and pays the charges of the sibling at once) or rejects it
 * with a reason. The three writes carry the `Idempotency-Key` of the person's intent: the same key and the same body answer the same result, whatever the
 * number of tries. Every amount is a `{ amount, currency }` string the server rounded; nothing here or after it parses, adds or rounds one.
 */
const PAYMENTS = "/api/v1/payments";
const BASE = `${PAYMENTS}/credit-transfers`;
const { list } = resourceClient(PAYMENTS);

export type CreditSiblingsRecord = CreditSiblingsOutput;
export type CreditSiblingRecord = CreditSiblingOutput;
export type CreditTransferRecord = CreditTransferOutput;
export type CreditTransferPageRecord = CreditTransferPageOutput;
export type CreditTransferStatus = CreditTransferOutput["status"];

export interface CreditTransferListParams extends PageParams {
  /** The transfers the student gives or receives. */
  readonly studentId: string;
  readonly status?: CreditTransferStatus | undefined;
}

const bearer = (token: string): Readonly<Record<string, string>> => ({ Authorization: `Bearer ${token}` });
const keyed = (token: string, idempotencyKey: string): Readonly<Record<string, string>> => ({ ...bearer(token), "Idempotency-Key": idempotencyKey });
const transferPath = (id: string): string => `${BASE}/${encodeURIComponent(id)}`;

/** The siblings of a student (they share a guardian) with what each owes per currency, as the server reads it now. */
export const listCreditSiblings = (token: string, studentId: string): Promise<ApiResult<CreditSiblingsRecord>> =>
  request({ method: "GET", path: `${BASE}/siblings?${new URLSearchParams({ studentId }).toString()}`, headers: bearer(token), schema: lenient(CreditSiblings) });

/** One page of the transfers of a student, as the server pages, filters and orders it (newest first when no `sort` is sent). */
export const listCreditTransfers = (token: string, params: CreditTransferListParams): Promise<ApiResult<CreditTransferPageRecord>> =>
  list("credit-transfers", lenient(CreditTransferPage), token, params);

/** Asks for the transfer: the server answers `201` with the pending request. Nothing moves until another person approves it. */
export const requestCreditTransfer = (token: string, body: CreditTransferRequestBody, idempotencyKey: string): Promise<ApiResult<CreditTransferRecord>> =>
  request({ method: "POST", path: BASE, headers: keyed(token, idempotencyKey), body, schema: lenient(CreditTransfer) });

/** Approves a pending request: the server posts the transfer in the ledger and applies the amount to the open charges of the sibling. */
export const approveCreditTransfer = (token: string, id: string, idempotencyKey: string): Promise<ApiResult<CreditTransferRecord>> =>
  request({ method: "POST", path: `${transferPath(id)}/approve`, headers: keyed(token, idempotencyKey), schema: lenient(CreditTransfer) });

/** Rejects a pending request with a reason: nothing is posted and the credit stays where it was. */
export const rejectCreditTransfer = (token: string, id: string, body: CreditTransferReasonBody, idempotencyKey: string): Promise<ApiResult<CreditTransferRecord>> =>
  request({ method: "POST", path: `${transferPath(id)}/reject`, headers: keyed(token, idempotencyKey), body, schema: lenient(CreditTransfer) });
