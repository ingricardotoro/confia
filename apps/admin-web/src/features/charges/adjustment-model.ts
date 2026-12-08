import { AdjustmentRequestBody, type AdjustmentRequestBody as RequestBody } from "@confia/contracts/admin";
import { reasonsFromSchema } from "../../shared/forms/schema-reasons.ts";
import { amountReasonOf, noteReasonOf } from "../../shared/forms/text-rules.ts";
import type { FieldReason } from "../../shared/forms/use-access-form.ts";
import type { Adjustment, StudentCharge } from "./charges-types.ts";

/** The bounds of the reason of a request and of a rejection, as the server holds them (20 to 500 characters once stripped of border spaces). */
export const ADJUSTMENT_REASON_MIN = 20;
export const ADJUSTMENT_REASON_MAX = 500;

/** The states a request is listed in, as the server derives them from its decision and the clock. */
export { ADJUSTMENT_LIST_STATUSES as ADJUSTMENT_STATUSES } from "./charges-search.ts";

export type AdjustmentField = "amount" | "reason";
export type AdjustmentValues = Readonly<Record<AdjustmentField, string>>;

export const ADJUSTMENT_CONTROL_IDS: Readonly<Record<AdjustmentField, string>> = {
  amount: "adjustment-amount",
  reason: "adjustment-reason",
};

/** What the model needs of the charge the adjustment is for: which one, and what is still owed on it, as the list showed it. */
export type AdjustableCharge = Pick<StudentCharge, "id" | "outstanding">;

export const initialAdjustmentValues = (): AdjustmentValues => ({ amount: "", reason: "" });

/**
 * The body of the request: the amount travels as the text the person typed, in the currency of the charge (an adjustment is always in the currency of
 * what it adjusts), never as a number; and the reason without the spaces at its borders, like the server strips it.
 */
export const requestBodyOf = (values: AdjustmentValues, charge: AdjustableCharge): RequestBody => ({
  chargeId: charge.id,
  amount: { amount: values.amount, currency: charge.outstanding.currency as RequestBody["amount"]["currency"] },
  reason: values.reason.trim(),
});

/** The reason of a request or a rejection: required, 20 to 500 characters, and no control characters. */
export const adjustmentReasonOf = (text: string): FieldReason | undefined => noteReasonOf(text, { min: ADJUSTMENT_REASON_MIN, max: ADJUSTMENT_REASON_MAX, required: true });

/** The digits of an amount typed or shown as text, apart: the whole part without its leading zeros and the decimals. */
function partsOf(text: string): { readonly whole: string; readonly fraction: string } {
  const [whole = "", fraction = ""] = text.split(".");
  return { whole: whole.replace(/^0+/, ""), fraction };
}

/**
 * Whether the amount typed is above the one shown, compared as text, digit by digit: the browser never turns an amount into a number, so a very large
 * one is judged as exactly as a small one. Both are amounts the checks of their characters already took. This only spares the person the obvious refusal:
 * the server compares again under lock when it approves, and refuses (409 `adjustment-exceeds-balance`) an amount that no longer fits.
 */
function isAbove(typed: string, limit: string): boolean {
  const a = partsOf(typed);
  const b = partsOf(limit);
  if (a.whole.length !== b.whole.length) return a.whole.length > b.whole.length;
  if (a.whole !== b.whole) return a.whole > b.whole;
  const width = Math.max(a.fraction.length, b.fraction.length);
  return a.fraction.padEnd(width, "0") > b.fraction.padEnd(width, "0");
}

/**
 * The reasons the request is refused before sending: the generated request, an amount judged on its characters (digits, up to two decimals, above zero)
 * and against what is outstanding on the charge as the list showed it, and a reason of 20 to 500 characters. Whether the charge is still in force, whether
 * a payment arrived since, and the amount against the balance at the moment of approval are the server's to decide.
 */
export function validateAdjustment(values: AdjustmentValues, charge: AdjustableCharge): Partial<Record<AdjustmentField, FieldReason>> {
  const own: Partial<Record<AdjustmentField, FieldReason>> = {};
  const amount = amountReasonOf(values.amount, true);
  if (amount !== undefined) own.amount = amount;
  else if (isAbove(values.amount, charge.outstanding.amount)) own.amount = "amount-above-outstanding";
  const reason = adjustmentReasonOf(values.reason);
  if (reason !== undefined) own.reason = reason;
  return { ...reasonsFromSchema(AdjustmentRequestBody, requestBodyOf(values, charge), ["reason"]), ...own };
}

/**
 * Whether the interface offers an adjustment on this charge: it is in force and something is still owed on it. A voided charge owes nothing, and one paid in
 * full has nothing to take off. Judged on the characters of the amount (a zero has no digit from 1 to 9). Display only: the server decides again.
 */
export const mayOfferAdjustment = (charge: Pick<StudentCharge, "status" | "outstanding">): boolean =>
  charge.status === "ACTIVE" && /[1-9]/.test(charge.outstanding.amount);

/**
 * Whether the interface offers Approve and Reject to this account: the request waits, and it was not the account that made it. Display only: the server
 * refuses the requester (403 `self-approval-forbidden`), in the use case and in the database, and decides every request again.
 */
export const mayOfferDecision = (request: Pick<Adjustment, "status" | "requestedBy">, accountId: string | undefined): boolean =>
  request.status === "PENDING" && (accountId === undefined || request.requestedBy !== accountId);
