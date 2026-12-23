import { describe, expect, it } from "vitest";
import { invoiceLine } from "../../shared/test-support/invoice-responses.ts";
import { creditNoteRequestOf, isAboveDecimal, lineFieldOf, mayOfferCreditNote, validateCreditNote, type CreditNoteValues } from "./credit-note-model.ts";

const HNL = (amount: string) => ({ amount, currency: "HNL" as const });
const line = (lineNumber: number, uncredited: string) => invoiceLine({ lineNumber, lineTotal: HNL("1150.00"), uncreditedTotal: HNL(uncredited) });
const values = (over: Record<string, string> = {}): CreditNoteValues => ({ [lineFieldOf(1)]: "", [lineFieldOf(2)]: "", reason: "amount_error", reasonText: "", ...over });

describe("the comparison of two amounts as text", () => {
  it.each([
    ["100.01", "100.00", true],
    ["100.00", "100.00", false],
    ["99.99", "100.00", false],
    ["100", "100.00", false],
    ["100.5", "100.50", false],
    ["0100", "99.99", true],
    ["9999999999.99", "9999999999.98", true],
    ["10000000000", "9999999999.99", true],
    ["0.01", "0", true],
  ])("%s above %s is %s, digit by digit and with no number in between", (typed, limit, expected) => {
    expect(isAboveDecimal(typed, limit)).toBe(expected);
  });
});

describe("what the form refuses before sending", () => {
  const lines = [line(1, "1150.00"), line(2, "300.00")];

  it("accepts an amount equal to what is left of the line and one below it", () => {
    expect(validateCreditNote(values({ [lineFieldOf(1)]: "1150.00", [lineFieldOf(2)]: "299.99" }), lines)).toEqual({});
  });

  it("refuses an amount above what is left of that line, only on that line", () => {
    expect(validateCreditNote(values({ [lineFieldOf(1)]: "10.00", [lineFieldOf(2)]: "300.01" }), lines)).toEqual({ [lineFieldOf(2)]: "amount-above-uncredited" });
  });

  it("refuses a form where no line is credited", () => {
    expect(validateCreditNote(values(), lines)).toEqual({ [lineFieldOf(1)]: "no-line-credited" });
  });

  it.each([
    ["0", "amount-positive"],
    ["0.00", "amount-positive"],
    ["-5", "amount-positive"],
    ["12.345", "amount-format"],
    ["1,000", "amount-format"],
    ["abc", "amount-format"],
  ])("refuses the amount %s as %s", (typed, reason) => {
    expect(validateCreditNote(values({ [lineFieldOf(1)]: typed }), lines)).toEqual({ [lineFieldOf(1)]: reason });
  });

  it("needs a reason, and an explanation when the reason is other", () => {
    expect(validateCreditNote(values({ [lineFieldOf(1)]: "1.00", reason: "" }), lines)).toEqual({ reason: "required" });
    expect(validateCreditNote(values({ [lineFieldOf(1)]: "1.00", reason: "other" }), lines)).toEqual({ reasonText: "required" });
    expect(validateCreditNote(values({ [lineFieldOf(1)]: "1.00", reason: "other", reasonText: "Cobro duplicado" }), lines)).toEqual({});
  });

  it("refuses an explanation longer than 500 characters", () => {
    expect(validateCreditNote(values({ [lineFieldOf(1)]: "1.00", reasonText: "x".repeat(501) }), lines)).toEqual({ reasonText: "too-long" });
  });

  it("does not hold a line against the bound when the server did not send it: the server decides", () => {
    const bare = [invoiceLine({ lineNumber: 1, uncreditedTotal: undefined })];
    expect(validateCreditNote(values({ [lineFieldOf(1)]: "99999.00" }), bare)).toEqual({});
  });
});

describe("the request", () => {
  const lines = [line(1, "1150.00"), line(2, "300.00")];

  it("sends only the lines with an amount, as text, with the currency of the line and the reason", () => {
    expect(creditNoteRequestOf(values({ [lineFieldOf(2)]: " 100.50 " }), lines)).toEqual({
      lines: [{ lineNumber: 2, amount: { amount: "100.50", currency: "HNL" } }],
      reason: "amount_error",
      reasonText: null,
    });
  });

  it("sends the explanation trimmed when there is one", () => {
    expect(creditNoteRequestOf(values({ [lineFieldOf(1)]: "1", reason: "other", reasonText: "  Cobro duplicado " }), lines).reasonText).toBe("Cobro duplicado");
  });
});

describe("whether the interface offers the credit note", () => {
  it("offers it on an issued or credited invoice with something left on a line", () => {
    expect(mayOfferCreditNote({ status: "issued", lines: [line(1, "0.01")] })).toBe(true);
    expect(mayOfferCreditNote({ status: "credited", lines: [line(1, "10.00")] })).toBe(true);
  });

  it("does not offer it on a voided invoice or when every line is credited", () => {
    expect(mayOfferCreditNote({ status: "voided", lines: [line(1, "10.00")] })).toBe(false);
    expect(mayOfferCreditNote({ status: "credited", lines: [line(1, "0.00"), line(2, "0")] })).toBe(false);
  });

  it("offers it when the server did not say what is left, and the server decides", () => {
    expect(mayOfferCreditNote({ status: "issued", lines: [invoiceLine({ uncreditedTotal: undefined })] })).toBe(true);
  });
});
