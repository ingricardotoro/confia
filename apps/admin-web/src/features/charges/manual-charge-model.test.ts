import { describe, expect, it } from "vitest";
import {
  MANUAL_CHARGE_REASON_MAX,
  MANUAL_CHARGE_REASON_MIN,
  initialManualChargeValues,
  mayOfferDecision,
  requestBodyOf,
  validateManualCharge,
  type ManualChargeValues,
} from "./manual-charge-model.ts";

const CONCEPT = "00000000-0000-4000-8000-000000007001";
const STUDENT = "00000000-0000-4000-8000-0000000000b1";
const ME = "00000000-0000-4000-8000-0000000000a1";
const OTHER = "00000000-0000-4000-8000-0000000000a2";

const valid = (override: Partial<ManualChargeValues> = {}): ManualChargeValues => ({
  paymentConceptId: CONCEPT,
  currency: "HNL",
  amount: "500.00",
  periodStart: "2027-02-01",
  dueOn: "2027-02-10",
  reason: "El estudiante perdió su carné y necesita uno nuevo",
  ...override,
});

describe("the request of a manual charge", () => {
  it("starts with the lempira chosen and nothing else", () => {
    expect(initialManualChargeValues()).toEqual({ paymentConceptId: "", currency: "HNL", amount: "", periodStart: "", dueOn: "", reason: "" });
  });

  it("builds the body with the amount as text and the currency, never as a number", () => {
    expect(requestBodyOf(valid(), STUDENT)).toEqual({
      studentId: STUDENT,
      paymentConceptId: CONCEPT,
      periodStart: "2027-02-01",
      dueOn: "2027-02-10",
      amount: { amount: "500.00", currency: "HNL" },
      reason: "El estudiante perdió su carné y necesita uno nuevo",
    });
  });

  it("finds nothing wrong with a request that holds", () => {
    expect(validateManualCharge(valid())).toEqual({});
  });

  it("asks for every field", () => {
    expect(validateManualCharge({ paymentConceptId: "", currency: "", amount: "", periodStart: "", dueOn: "", reason: "" })).toEqual({
      paymentConceptId: "required",
      currency: "required",
      amount: "required",
      periodStart: "required",
      dueOn: "required",
      reason: "required",
    });
  });

  it.each([
    ["0", "amount-positive"],
    ["0.00", "amount-positive"],
    ["-5.00", "amount-positive"],
    ["500.123", "amount-format"],
    ["5,00", "amount-format"],
    ["abc", "amount-format"],
  ] as const)("refuses the amount %s as %s, judged on its characters", (amount, reason) => {
    expect(validateManualCharge(valid({ amount }))).toEqual({ amount: reason });
  });

  it("refuses a month that does not begin on the first day, and a date that is not a day", () => {
    expect(validateManualCharge(valid({ periodStart: "2027-02-15" }))).toEqual({ periodStart: "first-of-month" });
    expect(validateManualCharge(valid({ periodStart: "02/01/2027" }))).toEqual({ periodStart: "format" });
    expect(validateManualCharge(valid({ dueOn: "mañana" }))).toEqual({ dueOn: "format" });
  });

  it("refuses a reason shorter than the minimum, longer than the maximum, or with a line break", () => {
    expect(validateManualCharge(valid({ reason: "corto" }))).toEqual({ reason: "cash-reason-length" });
    expect(validateManualCharge(valid({ reason: "x".repeat(MANUAL_CHARGE_REASON_MAX + 1) }))).toEqual({ reason: "cash-reason-length" });
    expect(validateManualCharge(valid({ reason: `${"x".repeat(MANUAL_CHARGE_REASON_MIN)}\nsegunda línea` }))).toEqual({ reason: "cash-reason-control" });
  });

  it("refuses a currency the server does not take", () => {
    expect(validateManualCharge(valid({ currency: "EUR" }))).toEqual({ currency: "format" });
  });
});

describe("who may be offered the decision", () => {
  const pending = { status: "PENDING", requestedBy: ME } as const;

  it("offers it to a person who is not the requester, on a pending request", () => {
    expect(mayOfferDecision(pending, OTHER)).toBe(true);
  });

  it("hides it from the requester: the server would refuse them", () => {
    expect(mayOfferDecision(pending, ME)).toBe(false);
  });

  it("offers it when the session does not say who the person is, and the server decides", () => {
    expect(mayOfferDecision(pending, undefined)).toBe(true);
  });

  it.each(["APPROVED", "REJECTED", "EXPIRED"] as const)("offers nothing on a %s request", (status) => {
    expect(mayOfferDecision({ status, requestedBy: ME }, OTHER)).toBe(false);
  });
});
