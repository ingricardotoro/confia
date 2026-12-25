/**
 * Query keys of the invoices, general to specific, so a prefix invalidates what it covers: everything the invoices show, every list, one list,
 * every detail, one detail. They sit in `shared` because two features use them and a feature never imports another: the payments look up the
 * invoice of a payment and issue it, and the invoicing area shows the invoice. Nothing writes a literal key inline.
 */
export const invoiceKeys = {
  all: ["invoicing", "invoices"] as const,
  lists: () => [...invoiceKeys.all, "list"] as const,
  list: (params: object) => [...invoiceKeys.lists(), params] as const,
  details: () => [...invoiceKeys.all, "detail"] as const,
  detail: (id: string) => [...invoiceKeys.details(), id] as const,
};

/**
 * The CAI ranges as the payments read them (to offer the active emission points) and as the issuance of an invoice changes them (it consumes a
 * number). The literal belongs to the invoicing feature keys (`caiRangeKeys`), whose prefix this repeats, so one invalidation reads both.
 */
export const caiRangeReadKeys = {
  all: ["invoicing", "cai-ranges"] as const,
  list: (params: object) => [...caiRangeReadKeys.all, "list", params] as const,
};

/** The credit notes, general to specific, like the invoices: everything they show, every detail, one detail. */
export const creditNoteKeys = {
  all: ["invoicing", "credit-notes"] as const,
  details: () => [...creditNoteKeys.all, "detail"] as const,
  detail: (id: string) => [...creditNoteKeys.details(), id] as const,
};

/**
 * The requests to void an invoice, general to specific, like the invoices: everything they show, every list, one list, every detail, one detail. They sit
 * in `shared` because the invoice detail writes them (it asks, approves and rejects) while the inbox of the invoicing area reads them.
 */
export const invoiceVoidKeys = {
  all: ["invoicing", "void-requests"] as const,
  lists: () => [...invoiceVoidKeys.all, "list"] as const,
  list: (params: object) => [...invoiceVoidKeys.lists(), params] as const,
  details: () => [...invoiceVoidKeys.all, "detail"] as const,
  detail: (id: string) => [...invoiceVoidKeys.details(), id] as const,
};
