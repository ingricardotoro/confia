import { noteReasonOf } from "../../shared/forms/text-rules.ts";
import type { FieldReason } from "../../shared/forms/use-access-form.ts";
import type { Payment, PaymentReversal, ReversalInForce } from "./payments-types.ts";

/** The bounds of the reason of a request and of a rejection, as the server holds them (20 to 500 characters once stripped of border spaces). */
export const REVERSAL_REASON_MIN = 20;
export const REVERSAL_REASON_MAX = 500;

/** The word a person types to approve a reversal (docs/ui-ux/04, section 8.2, level F4). */
export const REVERSAL_CONFIRMATION_WORD = "REVERSAR";

export { REVERSAL_LIST_STATUSES as REVERSAL_STATUSES } from "./payments-search.ts";

/** The reason of a request or a rejection: required, 20 to 500 characters, and no control characters. */
export const reversalReasonOf = (text: string): FieldReason | undefined =>
  noteReasonOf(text, { min: REVERSAL_REASON_MIN, max: REVERSAL_REASON_MAX, required: true });

/** How many characters the server counts: code points, so an emoji counts once. */
export const reasonLength = (text: string): number => Array.from(text.trim()).length;

/**
 * Whether the interface offers the request of a reversal on this payment: it is confirmed and has no request in force (pending or approved). A declared
 * or rejected payment is rejected, never reversed, and a reversed one cannot be reversed again. The credit a credit note left is not a payment someone made:
 * the database refuses its reversal, so it is not offered. Display only: the server decides again.
 */
export const mayOfferReversal = (payment: Pick<Payment, "status" | "reversal" | "method">): boolean =>
  payment.status === "confirmed" && payment.reversal === undefined && payment.method !== "CREDIT_NOTE";

/**
 * Whether the interface offers Approve and Reject to this account: the request waits, and it was not the account that made it. Display only: the server
 * refuses the requester (403 `self-approval-forbidden`), in the use case and in the database, and decides every request again.
 */
export const mayOfferReversalDecision = (request: Pick<PaymentReversal, "status" | "requestedBy">, accountId: string | undefined): boolean =>
  request.status === "PENDING" && (accountId === undefined || request.requestedBy !== accountId);

/** Whether the request in force of a payment is the one that waits for a decision. */
export const isPendingReversal = (reversal: Pick<ReversalInForce, "status"> | undefined): boolean => reversal?.status === "PENDING";
