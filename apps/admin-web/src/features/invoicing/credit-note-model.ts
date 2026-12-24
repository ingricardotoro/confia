import type { IssueCreditNoteRequest } from "@confia/contracts/admin";
import { amountReasonOf, noteReasonOf } from "../../shared/forms/text-rules.ts";
import type { FieldReason } from "../../shared/forms/use-access-form.ts";
import type { Invoice, InvoiceLine, InvoiceStatus } from "./invoicing-types.ts";

/** The reasons of the provisional catalog the API publishes, in the order a person reads them. */
export const CREDIT_NOTE_REASONS = ["amount_error", "concept_error", "later_scholarship_or_discount", "payment_refund", "other"] as const;
export type CreditNoteReason = (typeof CREDIT_NOTE_REASONS)[number];

/** The most the server takes of the explanation of a reason. */
export const REASON_TEXT_MAX = 500;

/** What the form holds: one text per line of the invoice (named by `lineFieldOf`), the reason and its explanation. */
export type CreditNoteValues = Readonly<Record<string, string>>;

/** The name of the field of a line of the invoice, by its position. */
export const lineFieldOf = (lineNumber: number): string => `line-${String(lineNumber)}`;

/** The id of the control of a field, which the error summary links to. */
export const controlIdOf = (field: string): string => `credit-note-${field}`;

type CreditableLine = Pick<InvoiceLine, "lineNumber" | "lineTotal" | "uncreditedTotal">;

/** The digits of an amount, apart: the whole part without its leading zeros and the decimals. */
function partsOf(text: string): { readonly whole: string; readonly fraction: string } {
  const [whole = "", fraction = ""] = text.split(".");
  return { whole: whole.replace(/^0+/, ""), fraction };
}

/**
 * Whether the amount typed is above the one shown, compared as text, digit by digit: the browser never turns an amount into a number, so a very large one
 * is judged as exactly as a small one. Both are amounts whose characters were already checked. It only spares the person the obvious refusal: the server
 * compares again under lock when it issues the note, and refuses (422 `credit-note-exceeds-uncredited`) an amount that no longer fits.
 */
export function isAboveDecimal(typed: string, limit: string): boolean {
  const a = partsOf(typed);
  const b = partsOf(limit);
  if (a.whole.length !== b.whole.length) return a.whole.length > b.whole.length;
  if (a.whole !== b.whole) return a.whole > b.whole;
  const width = Math.max(a.fraction.length, b.fraction.length);
  return a.fraction.padEnd(width, "0") > b.fraction.padEnd(width, "0");
}

/** Whether an amount shown as text has some digit from 1 to 9: there is something left. */
const hasValue = (amount: string): boolean => /[1-9]/.test(amount);

/**
 * The reasons the form is refused before sending. A line left empty is not credited; each line that has an amount is judged on its characters (digits, up to
 * two decimals, above zero) and against what the server says is left of that line; at least one line has an amount; the reason is chosen, and `other` needs
 * its explanation. The server decides again, under lock, with the notes that exist at that moment.
 */
export function validateCreditNote(values: CreditNoteValues, lines: readonly CreditableLine[]): Partial<Record<string, FieldReason>> {
  const reasons: Partial<Record<string, FieldReason>> = {};
  let credited = 0;
  for (const line of lines) {
    const field = lineFieldOf(line.lineNumber);
    const typed = (values[field] ?? "").trim();
    if (typed === "") continue;
    credited += 1;
    const amount = amountReasonOf(typed, true);
    if (amount !== undefined) reasons[field] = amount;
    else if (line.uncreditedTotal !== undefined && isAboveDecimal(typed, line.uncreditedTotal.amount)) reasons[field] = "amount-above-uncredited";
  }
  const first = lines[0];
  if (credited === 0 && first !== undefined) reasons[lineFieldOf(first.lineNumber)] = "no-line-credited";
  const reason = values.reason ?? "";
  if (!(CREDIT_NOTE_REASONS as readonly string[]).includes(reason)) reasons.reason = "required";
  const text = values.reasonText ?? "";
  const textReason = noteReasonOf(text, { min: 1, max: REASON_TEXT_MAX, required: reason === "other" });
  if (textReason !== undefined) reasons.reasonText = textReason;
  return reasons;
}

/** The lines the person credits, in the order of the invoice: those with an amount. */
export function creditedLinesOf<L extends CreditableLine>(values: CreditNoteValues, lines: readonly L[]): readonly { readonly line: L; readonly amount: string }[] {
  return lines.flatMap((line) => {
    const amount = (values[lineFieldOf(line.lineNumber)] ?? "").trim();
    return amount === "" ? [] : [{ line, amount }];
  });
}

/** The request as the server takes it: the amounts exactly as typed (trimmed), with the currency of the line, and the reason. */
export function creditNoteRequestOf(values: CreditNoteValues, lines: readonly CreditableLine[]): IssueCreditNoteRequest {
  const text = (values.reasonText ?? "").trim();
  return {
    lines: creditedLinesOf(values, lines).map(({ line, amount }) => ({
      lineNumber: line.lineNumber,
      amount: { amount, currency: (line.uncreditedTotal ?? line.lineTotal).currency },
    })),
    reason: values.reason as CreditNoteReason,
    reasonText: text === "" ? null : text,
  };
}

/**
 * Whether the interface offers the credit note on this invoice: it is not voided and some line has something left. When the server did not say what is left
 * of a line (an older answer), the line counts as having something. Display only: the server decides again.
 */
export const mayOfferCreditNote = (invoice: { readonly status: InvoiceStatus; readonly lines: readonly CreditableLine[] }): boolean =>
  invoice.status !== "voided" && invoice.lines.some((line) => line.uncreditedTotal === undefined || hasValue(line.uncreditedTotal.amount));

/** The invoice in the shape the credit note reads. */
export type CreditableInvoice = Pick<Invoice, "id" | "number" | "status" | "lines">;
