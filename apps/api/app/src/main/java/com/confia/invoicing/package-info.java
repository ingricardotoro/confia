/**
 * The {@code invoicing} capability: the fiscal documents of the SAR regime of Honduras (docs/04-cumplimiento-fiscal-sar.md).
 * Its first cut is the CAI ranges (docs/cortes/invoicing-cai-ranges.md): the registration of the ranges the SAR authorizes,
 * their activation by a person other than the registrant (dual control, docs/03-seguridad.md, section 5.3), their
 * suspension, and the consumption of each one (numbers used, days left, alert level), with the use case {@code
 * ManageCaiRanges} and its five routes under {@code /api/v1/invoicing/cai-ranges}. What the SAR authorized never changes
 * and a range is never deleted: the database refuses both.
 *
 * <p>Its second cut is the issuance of the invoice of a confirmed payment (docs/cortes/invoicing-invoice-issuance.md): the use case
 * {@code IssueInvoice} takes the next correlative of the active range of an establishment and emission point (INV-26, INV-27) and
 * stores an immutable document with its lines and exact totals (INV-25, INV-30), and {@code ViewInvoices} reads them, under {@code
 * /api/v1/invoicing/invoices}. It reads the payment, the charges, the receiver and the issuer through the public API of {@code
 * payments}, {@code charges}, {@code guardians} and {@code organization}, and implements {@code payments.application.api.InvoicedPayments},
 * the answer that stops the reversal of an invoiced payment.
 *
 * <p>Its third cut is the credit note (docs/cortes/invoicing-credit-notes.md): the use case {@code IssueCreditNote} corrects an invoice in whole or in part, line by
 * line, with a new immutable document numbered from a range of credit notes, a {@code CREDIT_NOTE} transaction in the ledger built from the postings the
 * credited charges made and the credit the student keeps (INV-25, INV-26, INV-29, INV-30), and {@code ViewCreditNotes} reads it. Every fiscal value of the note is
 * provisional (risk R02).
 *
 * <p>Its fourth cut is the void of an invoice (docs/cortes/invoicing-invoice-voids.md): the use cases {@code RequestInvoiceVoid} and {@code DecideInvoiceVoid}
 * ask to void an issued invoice and decide it in two steps by two different people (the one who issued it never decides), and {@code ViewInvoiceVoidRequests}
 * reads the requests. Approving moves the invoice to {@code voided} in the transaction of the decision and posts nothing to the ledger; its number stays
 * consumed and its payment can be invoiced again or reversed. The time of both steps is the clock of the database. Every value is provisional (risk R02).
 *
 * <p>Out of scope of the invoice cut: the continuity report and the sales book, the fiscal PDF, the automatic
 * issuance, the alert thresholds per institution and the {@code CaiRangeThresholdReached} event, and the expiry of a pending
 * approval. Every format and threshold that docs/04 marks as PENDING VALIDATION is provisional here, and no real fiscal document is
 * issued until the accountant validates them (risk R02).
 */
package com.confia.invoicing;
