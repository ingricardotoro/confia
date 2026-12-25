import { RequestInvoiceVoidRequest, type RequestInvoiceVoidRequest as RequestBody } from "@confia/contracts/admin";
import { reasonsFromSchema } from "../../shared/forms/schema-reasons.ts";
import { noteReasonOf } from "../../shared/forms/text-rules.ts";
import type { FieldReason } from "../../shared/forms/use-access-form.ts";
import type { Invoice, InvoiceVoidRequest } from "./invoicing-types.ts";

/** The reasons of the provisional catalog the API publishes, in the order a person reads them. */
export const INVOICE_VOID_REASONS = ["receiver_data_error", "payment_registered_in_error", "issued_in_error", "other"] as const;
export type InvoiceVoidReason = (typeof INVOICE_VOID_REASONS)[number];

/** The bounds of the explanation, as the server holds them (20 to 500 characters once stripped of border spaces). */
export const INVOICE_VOID_TEXT_MIN = 20;
export const INVOICE_VOID_TEXT_MAX = 500;

/** The word a person types to approve a void (docs/ui-ux/04, section 8.2, level F4). */
export const INVOICE_VOID_CONFIRMATION_WORD = "ANULAR";

export { INVOICE_VOID_LIST_STATUSES as INVOICE_VOID_STATUSES } from "./invoicing-search.ts";

export type InvoiceVoidField = "reason" | "reasonText";
export type InvoiceVoidValues = Readonly<Record<InvoiceVoidField, string>>;

export const INVOICE_VOID_CONTROL_IDS: Readonly<Record<InvoiceVoidField, string>> = {
  reason: "invoice-void-reason",
  reasonText: "invoice-void-reason-text",
};

/** The request as the server takes it: the reason of the catalog and the text without the spaces at its borders, like the server strips it. */
export const invoiceVoidBodyOf = (values: InvoiceVoidValues): RequestBody => ({
  reason: values.reason as InvoiceVoidReason,
  reasonText: values.reasonText.trim(),
});

/**
 * The reasons the request is refused before sending: the reason is one of the catalog, and the explanation has 20 to 500 characters (counted as the server
 * counts them) and no control characters, which is also what the generated request holds. The server decides again: whether the invoice may still be
 * voided (the day, the credit notes, another pending request) is its to say.
 */
export function validateInvoiceVoidRequest(values: InvoiceVoidValues): Partial<Record<InvoiceVoidField, FieldReason>> {
  const own: Partial<Record<InvoiceVoidField, FieldReason>> = {};
  if (!(INVOICE_VOID_REASONS as readonly string[]).includes(values.reason)) own.reason = "required";
  const text = noteReasonOf(values.reasonText, { min: INVOICE_VOID_TEXT_MIN, max: INVOICE_VOID_TEXT_MAX, required: true });
  if (text !== undefined) own.reasonText = text;
  return { ...reasonsFromSchema(RequestInvoiceVoidRequest, invoiceVoidBodyOf(values), ["reason", "reasonText"]), ...own };
}

/**
 * Whether the interface offers the request of a void on this invoice: it is issued, has no credit notes and has no request waiting. A request already
 * rejected or expired does not stop a new one. Display only: the server decides again, and also the day (only the day of the issuance) and the permission.
 */
export const mayOfferVoidRequest = (invoice: Pick<Invoice, "status" | "creditNotes" | "voidRequest">): boolean =>
  invoice.status === "issued" && (invoice.creditNotes ?? []).length === 0 && invoice.voidRequest?.status !== "PENDING";

/**
 * Whether the interface offers Approve and Reject to this account: the request waits, and it was neither the account that made it nor the one that issued
 * the invoice. Display only: the server refuses both (403 `invoice-void-requester-cannot-decide` and `invoice-void-issuer-cannot-decide`), in the use case
 * and in the database, and decides every request again.
 */
export const mayOfferVoidDecision = (request: Pick<InvoiceVoidRequest, "status" | "requestedBy" | "issuedBy">, accountId: string | undefined): boolean =>
  request.status === "PENDING" && (accountId === undefined || (request.requestedBy !== accountId && request.issuedBy !== accountId));
