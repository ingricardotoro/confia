import { ManualChargeRequestBody, type ManualChargeRequestBody as RequestBody } from "@confia/contracts/admin";
import { reasonsFromSchema } from "../../shared/forms/schema-reasons.ts";
import { amountReasonOf, noteReasonOf } from "../../shared/forms/text-rules.ts";
import type { FieldReason } from "../../shared/forms/use-access-form.ts";
import type { ManualCharge } from "./charges-types.ts";

/** The bounds of the reason of a request and of a rejection, as the server holds them (20 to 500 characters once stripped of border spaces). */
export const MANUAL_CHARGE_REASON_MIN = 20;
export const MANUAL_CHARGE_REASON_MAX = 500;

/** The states a request is listed in, as the server derives them from its decision and the clock. */
export const MANUAL_CHARGE_STATUSES = ["PENDING", "APPROVED", "REJECTED", "EXPIRED"] as const;

/** The currencies the server takes for a manual charge. */
export const MANUAL_CHARGE_CURRENCIES = ["HNL", "USD"] as const;

export type ManualChargeField = "paymentConceptId" | "currency" | "amount" | "periodStart" | "dueOn" | "reason";
export type ManualChargeValues = Readonly<Record<ManualChargeField, string>>;

export const MANUAL_CHARGE_CONTROL_IDS: Readonly<Record<ManualChargeField, string>> = {
  paymentConceptId: "manual-charge-concept",
  currency: "manual-charge-currency",
  amount: "manual-charge-amount",
  periodStart: "manual-charge-period",
  dueOn: "manual-charge-due",
  reason: "manual-charge-reason",
};

/** The fields the generated request judges by itself: the amount and its currency are judged here, on their own fields. */
const SCHEMA_FIELDS: ManualChargeField[] = ["paymentConceptId", "periodStart", "dueOn", "reason"];
const ISO_DAY = /^\d{4}-\d{2}-\d{2}$/;

export const initialManualChargeValues = (): ManualChargeValues => ({ paymentConceptId: "", currency: "HNL", amount: "", periodStart: "", dueOn: "", reason: "" });

/**
 * The body of the request: the amount travels as the text the person typed and its currency, never as a number. The tax and the total are not sent:
 * the server computes them and answers them.
 */
export const requestBodyOf = (values: ManualChargeValues, studentId: string): RequestBody => ({
  studentId,
  paymentConceptId: values.paymentConceptId,
  periodStart: values.periodStart,
  dueOn: values.dueOn,
  amount: { amount: values.amount, currency: values.currency as RequestBody["amount"]["currency"] },
  reason: values.reason,
});

/** The reason of a request or a rejection: required, 20 to 500 characters, and no control characters. */
export const manualChargeReasonOf = (text: string): FieldReason | undefined =>
  noteReasonOf(text, { min: MANUAL_CHARGE_REASON_MIN, max: MANUAL_CHARGE_REASON_MAX, required: true });

/** The reason a date typed as a day is refused: empty, not a day, or (for the month) not the first day. Judged on the text, so no zone moves the day. */
function dayReason(raw: string, firstOfMonth: boolean): FieldReason | undefined {
  if (raw === "") return "required";
  if (!ISO_DAY.test(raw)) return "format";
  return firstOfMonth && !raw.endsWith("-01") ? "first-of-month" : undefined;
}

/** The student is chosen before the form opens, so the schema is shown a placeholder that holds: the form has no field for it. */
const CHOSEN_STUDENT = "00000000-0000-4000-8000-000000000000";

/**
 * The reasons the request is refused before sending: the generated request, an amount judged on its characters, a month that begins on the first day
 * and a reason of 20 to 500 characters. Whether the due date is inside the window of the month, whether the concept is active and whether the student
 * is enrolled are the server's to decide.
 */
export function validateManualCharge(values: ManualChargeValues): Partial<Record<ManualChargeField, FieldReason>> {
  const own: Partial<Record<ManualChargeField, FieldReason>> = {};
  if (values.paymentConceptId === "") own.paymentConceptId = "required";
  // The currency travels nested in the amount, so the schema reports it under the amount: it is judged here, on its own field.
  if (values.currency === "") own.currency = "required";
  else if (!(MANUAL_CHARGE_CURRENCIES as readonly string[]).includes(values.currency)) own.currency = "format";
  const amount = amountReasonOf(values.amount, true);
  if (amount !== undefined) own.amount = amount;
  const period = dayReason(values.periodStart, true);
  if (period !== undefined) own.periodStart = period;
  const due = dayReason(values.dueOn, false);
  if (due !== undefined) own.dueOn = due;
  const reason = manualChargeReasonOf(values.reason);
  if (reason !== undefined) own.reason = reason;
  return { ...reasonsFromSchema(ManualChargeRequestBody, requestBodyOf(values, CHOSEN_STUDENT), SCHEMA_FIELDS), ...own };
}

/**
 * Whether the interface offers Approve and Reject to this account: the request waits, and it was not the account that made it. Display only: the server
 * refuses the requester (403 `self-approval-forbidden`), in the use case and in the database, and decides every request again.
 */
export const mayOfferDecision = (request: Pick<ManualCharge, "status" | "requestedBy">, accountId: string | undefined): boolean =>
  request.status === "PENDING" && (accountId === undefined || request.requestedBy !== accountId);
