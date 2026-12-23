import type { CaiRangeResponseOutput, CreditNoteLineResponseOutput, CreditNoteResponseOutput, InvoiceLineResponseOutput, InvoiceResponseOutput } from "@confia/contracts/admin";

// Types the presentation components of this feature read. They come from the generated contracts, not from shared/api: a presentation
// component never imports the API client module, not even for a type (admin-presentation-is-pure).
export type CaiRange = CaiRangeResponseOutput;
export type CaiRangeStatus = CaiRange["status"];
export type CaiAlertLevel = CaiRange["consumption"]["alertLevel"];
export type Invoice = InvoiceResponseOutput;
export type InvoiceLine = InvoiceLineResponseOutput;
export type InvoiceStatus = Invoice["status"];
export type CreditNote = CreditNoteResponseOutput;
export type CreditNoteLine = CreditNoteLineResponseOutput;
/** What the invoice lists of one of its notes. */
export type CreditNoteSummary = NonNullable<Invoice["creditNotes"]>[number];
