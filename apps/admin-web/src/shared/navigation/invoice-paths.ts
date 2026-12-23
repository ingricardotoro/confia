/**
 * The address of the invoices and of the payment they come from. They live in `shared` because two features name them: the invoicing area,
 * which owns the invoice screen, and the payments, which open it after issuing and which the invoice links back to. A feature never imports
 * another, so the paths are the one thing both may share.
 */
export const INVOICES_PATH = "/invoicing/invoices";

/** The address of one invoice. The id is encoded, so it can never change the path. */
export const invoicePath = (id: string): string => `${INVOICES_PATH}/${encodeURIComponent(id)}`;

/**
 * What the issuance leaves in the history entry of the invoice it opens, so the invoice can say that it was just issued. It is in the entry and
 * not in the address: a shared link never repeats the announcement.
 */
export const INVOICE_ISSUED_STATE = { invoiceIssued: true } as const;

/** The address of the credit notes and of one of them. The id is encoded, so it can never change the path. */
export const CREDIT_NOTES_PATH = "/invoicing/credit-notes";
export const creditNotePath = (id: string): string => `${CREDIT_NOTES_PATH}/${encodeURIComponent(id)}`;

/** What the issuance of a credit note leaves in the history entry of the note it opens, so the note can say that it was just issued. */
export const CREDIT_NOTE_ISSUED_STATE = { creditNoteIssued: true } as const;
