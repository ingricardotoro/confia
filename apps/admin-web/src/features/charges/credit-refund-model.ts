import { CreditRefundRequestBody, type CreditRefundRequestBody as RequestBody } from "@confia/contracts/admin";
import type { Permission } from "../../shared/permissions/permission-codes.ts";
import { reasonsFromSchema } from "../../shared/forms/schema-reasons.ts";
import { amountReasonOf, noteReasonOf } from "../../shared/forms/text-rules.ts";
import type { FieldReason } from "../../shared/forms/use-access-form.ts";
import type { CreditRefund } from "./charges-types.ts";

/** The bounds of the reason of a request, a rejection and a cancellation, as the server holds them (20 to 500 characters once stripped of border spaces). */
export const REFUND_REASON_MIN = 20;
export const REFUND_REASON_MAX = 500;
/** The bounds of the bank and of the reference of the transfer that delivers a refund, as the server holds them. */
export const REFUND_BANK_MAX = 80;
export const REFUND_REFERENCE_MIN = 4;
export const REFUND_REFERENCE_MAX = 40;

/** Refunds per page of the list: the server pages them and the size is the screen's. */
export const REFUND_LIST_SIZE = 10;

export const REFUND_METHODS = ["CASH", "BANK_TRANSFER"] as const;
export type RefundMethod = (typeof REFUND_METHODS)[number];

export type RefundField = "guardian" | "method" | "amount" | "reason";
export type RefundValues = Readonly<Record<RefundField, string>>;

export const REFUND_CONTROL_IDS: Readonly<Record<RefundField, string>> = {
  guardian: "credit-refund-guardian",
  method: "credit-refund-method",
  amount: "credit-refund-amount",
  reason: "credit-refund-reason",
};

/** The id of the reason of a rejection and of a cancellation, so the form can move the focus to it. */
export const REFUND_DECISION_REASON_ID = "credit-refund-decision-reason";

export type DeliveryField = "bankName" | "reference";
export type DeliveryValues = Readonly<Record<DeliveryField, string>>;
export const DELIVERY_CONTROL_IDS: Readonly<Record<DeliveryField, string>> = {
  bankName: "credit-refund-bank-name",
  reference: "credit-refund-reference",
};

export const initialRefundValues = (): RefundValues => ({ guardian: "", method: "", amount: "", reason: "" });
export const initialDeliveryValues = (): DeliveryValues => ({ bankName: "", reference: "" });

/** How many characters the server counts: code points, so an emoji counts once. */
export const refundTextLength = (text: string): number => Array.from(text.trim()).length;

/**
 * The body of the request: the amount travels as the text the person typed, in the currency of the credit, never as a number; the reason without the spaces at
 * its borders, like the server strips it.
 */
export const refundBodyOf = (values: RefundValues, studentId: string, currency: string): RequestBody => ({
  studentId,
  guardianId: values.guardian,
  method: values.method === "BANK_TRANSFER" ? "BANK_TRANSFER" : "CASH",
  amount: { amount: values.amount, currency },
  reason: values.reason.trim(),
});

/** The reason of a request, a rejection or a cancellation: required, 20 to 500 characters, and no control characters. */
export const refundReasonOf = (text: string): FieldReason | undefined => noteReasonOf(text, { min: REFUND_REASON_MIN, max: REFUND_REASON_MAX, required: true });

/**
 * The reasons the request is refused before sending: a guardian and a method chosen, an amount judged on its characters (digits, up to two decimals, above
 * zero) and a reason of 20 to 500 characters, with the generated request schema judging what it bounds. Whether the credit reaches the amount, and whether the
 * guardian is a current one, is the server's to decide, under lock, when the request is made and again when it is approved: the browser compares nothing.
 */
export function validateRefund(values: RefundValues, studentId: string, currency: string): Partial<Record<RefundField, FieldReason>> {
  const own: Partial<Record<RefundField, FieldReason>> = {};
  if (values.guardian === "") own.guardian = "required";
  if (!(REFUND_METHODS as readonly string[]).includes(values.method)) own.method = "required";
  const amount = amountReasonOf(values.amount, true);
  if (amount !== undefined) own.amount = amount;
  const reason = refundReasonOf(values.reason);
  if (reason !== undefined) own.reason = reason;
  return { ...reasonsFromSchema(CreditRefundRequestBody, refundBodyOf(values, studentId, currency), ["reason"]), ...own };
}

/** What the delivery by transfer sends: the bank and the reference without the spaces at their borders, like the server strips them. */
export const deliveryBodyOf = (values: DeliveryValues): { readonly bankName: string; readonly reference: string } => ({
  bankName: values.bankName.trim(),
  reference: values.reference.trim(),
});

/** The reasons the delivery by transfer is refused before sending: the bank (up to 80 characters) and the reference (4 to 40) are required. */
export function validateDelivery(values: DeliveryValues): Partial<Record<DeliveryField, FieldReason>> {
  const reasons: Partial<Record<DeliveryField, FieldReason>> = {};
  const bank = refundTextLength(values.bankName);
  if (bank === 0) reasons.bankName = "required";
  else if (bank > REFUND_BANK_MAX) reasons.bankName = "too-long";
  const reference = refundTextLength(values.reference);
  if (reference === 0) reasons.reference = "required";
  else if (reference < REFUND_REFERENCE_MIN || reference > REFUND_REFERENCE_MAX) reasons.reference = "reference-length";
  return reasons;
}

/**
 * Whether the interface offers Approve and Reject to this account: the request waits, and it was not the account that made it. Display only: the server
 * refuses the requester (403 `self-approval-forbidden`), in the use case and in the database, and decides every request again.
 */
export const mayOfferRefundDecision = (refund: Pick<CreditRefund, "status" | "requestedBy">, accountId: string | undefined): boolean =>
  refund.status === "PENDING" && (accountId === undefined || refund.requestedBy !== accountId);

/** Whether the interface offers Cancel: the refund is approved and nobody delivered it. There is no rule about who asked. The server decides again. */
export const mayOfferRefundCancel = (refund: Pick<CreditRefund, "status">): boolean => refund.status === "APPROVED";

/**
 * Whether the interface offers "Mark as delivered": the refund is approved, and the account holds what its method needs (a cashier for cash, whoever registers
 * payments for a transfer). Whether the cashier has a session open is the server's to say (409 `cash-session-not-open`). The server decides again.
 */
export const mayOfferRefundDelivery = (refund: Pick<CreditRefund, "status" | "method">, can: (permission: Permission) => boolean): boolean =>
  refund.status === "APPROVED" && can(refund.method === "CASH" ? "cashbox:create" : "payments:create");
