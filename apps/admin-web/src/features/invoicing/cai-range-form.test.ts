import { describe, expect, it } from "vitest";
import { candidateOf, crossFieldIssues, initialCaiRangeValues, saveOf, validateCaiRange, validateSuspension, type CaiRangeValues } from "./cai-range-form.ts";

const VALID: CaiRangeValues = {
  cai: "A1B2C3-D4E5F6",
  documentType: "invoice",
  establishmentCode: "001",
  emissionPointCode: "002",
  rangeFrom: "1",
  rangeTo: "1000",
  authorizedOn: "2026-11-01",
  issuanceDeadline: "2027-07-01",
};

describe("the form of a CAI range", () => {
  it("starts empty, with the invoice as the document type", () => {
    expect(initialCaiRangeValues()).toEqual({
      cai: "",
      documentType: "invoice",
      establishmentCode: "",
      emissionPointCode: "",
      rangeFrom: "",
      rangeTo: "",
      authorizedOn: "",
      issuanceDeadline: "",
    });
  });

  it("builds the body with the bounds as whole numbers and everything else as typed", () => {
    expect(saveOf(VALID)).toEqual({
      cai: "A1B2C3-D4E5F6",
      documentType: "invoice",
      establishmentCode: "001",
      emissionPointCode: "002",
      rangeFrom: 1,
      rangeTo: 1000,
      authorizedOn: "2026-11-01",
      issuanceDeadline: "2027-07-01",
    });
  });

  it("keeps a bound that is not a whole number as the text, so the schema refuses it", () => {
    expect(candidateOf({ ...VALID, rangeFrom: "1.5", rangeTo: "abc" })).toMatchObject({ rangeFrom: "1.5", rangeTo: "abc" });
    // The first integer a browser cannot read without losing a digit stays text.
    expect(candidateOf({ ...VALID, rangeTo: "9007199254740992" })).toMatchObject({ rangeTo: "9007199254740992" });
  });

  it("accepts a complete range, one of a single number, and the largest bound a browser reads exactly", () => {
    expect(validateCaiRange(VALID)).toEqual({});
    expect(validateCaiRange({ ...VALID, rangeFrom: "5", rangeTo: "5" })).toEqual({});
    expect(validateCaiRange({ ...VALID, rangeTo: "9007199254740991" })).toEqual({});
  });

  it("asks for every field when the form is empty", () => {
    expect(validateCaiRange({ ...initialCaiRangeValues() })).toEqual({
      cai: "required",
      establishmentCode: "required",
      emissionPointCode: "required",
      rangeFrom: "required",
      rangeTo: "required",
      authorizedOn: "required",
      issuanceDeadline: "required",
    });
  });

  it("refuses a CAI or a code outside the provisional alphabet, and one that is too long", () => {
    expect(validateCaiRange({ ...VALID, cai: "A1 B2" }).cai).toBe("format");
    expect(validateCaiRange({ ...VALID, cai: "A".repeat(51) }).cai).toBe("too-long");
    expect(validateCaiRange({ ...VALID, establishmentCode: "00-1" }).establishmentCode).toBe("format");
    expect(validateCaiRange({ ...VALID, emissionPointCode: "1".repeat(11) }).emissionPointCode).toBe("too-long");
  });

  it("refuses a bound that is zero, negative, fractional, text or beyond what a browser reads exactly", () => {
    for (const rangeFrom of ["0", "-1", "1.5", "abc", "9007199254740992"]) {
      expect(validateCaiRange({ ...VALID, rangeFrom }).rangeFrom, rangeFrom).toBe("positive-whole");
    }
  });

  it("refuses a date outside 2000 to 2100 with the text of the window, and a date that does not exist", () => {
    expect(validateCaiRange({ ...VALID, authorizedOn: "1999-12-31" }).authorizedOn).toBe("date-range");
    expect(validateCaiRange({ ...VALID, issuanceDeadline: "2101-01-01" }).issuanceDeadline).toBe("date-range");
    expect(validateCaiRange({ ...VALID, authorizedOn: "2000-01-01", issuanceDeadline: "2100-12-31" })).toEqual({});
    expect(validateCaiRange({ ...VALID, authorizedOn: "2026-02-30" }).authorizedOn).toBe("format");
  });
});

describe("the rules between fields", () => {
  it("accepts a last number equal to the first and a deadline the day after the authorization", () => {
    expect(crossFieldIssues({ ...VALID, rangeFrom: "7", rangeTo: "7", authorizedOn: "2026-11-01", issuanceDeadline: "2026-11-02" })).toEqual([]);
  });

  it("refuses a last number before the first, under the last number", () => {
    expect(crossFieldIssues({ ...VALID, rangeFrom: "10", rangeTo: "9" })).toEqual([{ field: "rangeTo", reason: "range-order" }]);
  });

  it("refuses a deadline equal to the authorization day and one before it, under the deadline", () => {
    expect(crossFieldIssues({ ...VALID, authorizedOn: "2026-11-01", issuanceDeadline: "2026-11-01" })).toEqual([{ field: "issuanceDeadline", reason: "deadline-order" }]);
    expect(crossFieldIssues({ ...VALID, authorizedOn: "2026-11-01", issuanceDeadline: "2026-10-31" })).toEqual([{ field: "issuanceDeadline", reason: "deadline-order" }]);
  });

  it("names both when both break", () => {
    expect(crossFieldIssues({ ...VALID, rangeFrom: "10", rangeTo: "9", issuanceDeadline: "2026-11-01" })).toEqual([
      { field: "rangeTo", reason: "range-order" },
      { field: "issuanceDeadline", reason: "deadline-order" },
    ]);
  });
});

describe("the reason of a suspension", () => {
  it("is required, and a blank one counts as missing", () => {
    expect(validateSuspension({ reason: "" })).toEqual({ reason: "required" });
    expect(validateSuspension({ reason: "   " })).toEqual({ reason: "required" });
  });

  it("accepts up to 500 characters and refuses one more", () => {
    expect(validateSuspension({ reason: "m".repeat(500) })).toEqual({});
    expect(validateSuspension({ reason: "m".repeat(501) })).toEqual({ reason: "too-long" });
  });

  it("refuses a control character, a line break included", () => {
    expect(validateSuspension({ reason: "Error de\ncaptura" })).toEqual({ reason: "format" });
  });

  it("accepts a plain reason", () => {
    expect(validateSuspension({ reason: "Error de captura del número final" })).toEqual({});
  });
});
