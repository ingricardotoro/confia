import { CreditTransferRequestBody, type CreditTransferRequestBody as RequestBody } from "@confia/contracts/admin";
import { reasonsFromSchema } from "../../shared/forms/schema-reasons.ts";
import { amountReasonOf, noteReasonOf } from "../../shared/forms/text-rules.ts";
import type { FieldReason } from "../../shared/forms/use-access-form.ts";
import type { CreditTransfer } from "./charges-types.ts";

/** The bounds of the reason of a request and of a rejection, as the server holds them (20 to 500 characters once stripped of border spaces). */
export const TRANSFER_REASON_MIN = 20;
export const TRANSFER_REASON_MAX = 500;

/** Transfers per page of the list: the server pages them and the size is the screen's. */
export const TRANSFER_LIST_SIZE = 10;

export type TransferField = "sibling" | "amount" | "reason";
export type TransferValues = Readonly<Record<TransferField, string>>;

export const TRANSFER_CONTROL_IDS: Readonly<Record<TransferField, string>> = {
  sibling: "credit-transfer-sibling",
  amount: "credit-transfer-amount",
  reason: "credit-transfer-reason",
};

/** The id of the reason of a rejection, so the form can move the focus to it. */
export const TRANSFER_REJECT_REASON_ID = "credit-transfer-reject-reason";

export const initialTransferValues = (): TransferValues => ({ sibling: "", amount: "", reason: "" });

/**
 * The body of the request: the amount travels as the text the person typed, in the currency of the credit, never as a number; the reason without the spaces at
 * its borders, like the server strips it.
 */
export const transferBodyOf = (values: TransferValues, fromStudentId: string, currency: string): RequestBody => ({
  fromStudentId,
  toStudentId: values.sibling,
  amount: { amount: values.amount, currency },
  reason: values.reason.trim(),
});

/** The reason of a request or a rejection: required, 20 to 500 characters, and no control characters. */
export const transferReasonOf = (text: string): FieldReason | undefined => noteReasonOf(text, { min: TRANSFER_REASON_MIN, max: TRANSFER_REASON_MAX, required: true });

/**
 * The reasons the request is refused before sending: a sibling chosen, an amount judged on its characters (digits, up to two decimals, above zero) and a
 * reason of 20 to 500 characters, with the generated request schema judging what it bounds. Whether the credit or the debt of the sibling reaches the amount
 * is the server's to decide, under lock, when the request is made and again when it is approved: the browser compares and calculates nothing.
 */
export function validateTransfer(values: TransferValues, fromStudentId: string, currency: string): Partial<Record<TransferField, FieldReason>> {
  const own: Partial<Record<TransferField, FieldReason>> = {};
  if (values.sibling === "") own.sibling = "required";
  const amount = amountReasonOf(values.amount, true);
  if (amount !== undefined) own.amount = amount;
  const reason = transferReasonOf(values.reason);
  if (reason !== undefined) own.reason = reason;
  return { ...reasonsFromSchema(CreditTransferRequestBody, transferBodyOf(values, fromStudentId, currency), ["reason"]), ...own };
}

/**
 * Whether the interface offers Approve and Reject to this account: the request waits, and it was not the account that made it. Display only: the server
 * refuses the requester (403 `self-approval-forbidden`), in the use case and in the database, and decides every request again.
 */
export const mayOfferTransferDecision = (request: Pick<CreditTransfer, "status" | "requestedBy">, accountId: string | undefined): boolean =>
  request.status === "PENDING" && (accountId === undefined || request.requestedBy !== accountId);

/** How many characters the server counts: code points, so an emoji counts once. */
export const transferReasonLength = (text: string): number => Array.from(text.trim()).length;
