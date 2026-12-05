import { describe, expect, it } from "vitest";
import {
  ADJUSTMENT_REASON_MAX,
  ADJUSTMENT_REASON_MIN,
  initialAdjustmentValues,
  mayOfferAdjustment,
  mayOfferDecision,
  requestBodyOf,
  validateAdjustment,
  type AdjustmentValues,
} from "./adjustment-model.ts";

const CHARGE = "00000000-0000-4000-8000-00000000d001";
const ME = "00000000-0000-4000-8000-0000000000a1";
const OTHER = "00000000-0000-4000-8000-0000000000a2";
const OUTSTANDING = { amount: "1500.00", currency: "HNL" };
const REASON = "Se cobró de más por un error de captura en la caja";

const valid = (override: Partial<AdjustmentValues> = {}): AdjustmentValues => ({ amount: "100.00", reason: REASON, ...override });
const check = (override: Partial<AdjustmentValues> = {}, outstanding = OUTSTANDING) => validateAdjustment(valid(override), { id: CHARGE, outstanding });

describe("the request of an adjustment", () => {
  it("starts empty", () => {
    expect(initialAdjustmentValues()).toEqual({ amount: "", reason: "" });
  });

  it("builds the body with the amount as text and the currency of the charge, never as a number", () => {
    expect(requestBodyOf(valid(), { id: CHARGE, outstanding: OUTSTANDING })).toEqual({
      chargeId: CHARGE,
      amount: { amount: "100.00", currency: "HNL" },
      reason: REASON,
    });
  });

  it("sends the reason without the spaces at its borders, like the server strips it", () => {
    expect(requestBodyOf(valid({ reason: `  ${REASON}  ` }), { id: CHARGE, outstanding: { amount: "10.00", currency: "USD" } }).reason).toBe(REASON);
  });

  it("takes the currency of the charge, whatever it is", () => {
    expect(requestBodyOf(valid(), { id: CHARGE, outstanding: { amount: "10.00", currency: "USD" } }).amount.currency).toBe("USD");
  });

  it("finds nothing wrong with a request that holds", () => {
    expect(check()).toEqual({});
  });

  it("asks for both fields", () => {
    expect(check({ amount: "", reason: "" })).toEqual({ amount: "required", reason: "required" });
  });

  it.each([
    ["0", "amount-positive"],
    ["0.00", "amount-positive"],
    ["-5.00", "amount-positive"],
    ["100.123", "amount-format"],
    ["100,00", "amount-format"],
    ["abc", "amount-format"],
  ] as const)("refuses the amount %s as %s, judged on its characters", (amount, reason) => {
    expect(check({ amount })).toEqual({ amount: reason });
  });

  it("takes an amount equal to what is outstanding, in any way of writing it", () => {
    expect(check({ amount: "1500.00" })).toEqual({});
    expect(check({ amount: "1500" })).toEqual({});
    expect(check({ amount: "1500.0" })).toEqual({});
    expect(check({ amount: "0001500.00" })).toEqual({});
  });

  it.each(["1500.01", "1501", "10000", "99999999.99", "1500.10"])("refuses %s because it is above what is outstanding", (amount) => {
    expect(check({ amount })).toEqual({ amount: "amount-above-outstanding" });
  });

  it("takes one cent and the cents just below what is outstanding", () => {
    expect(check({ amount: "0.01" })).toEqual({});
    expect(check({ amount: "1499.99" })).toEqual({});
    expect(check({ amount: "99.99" }, { amount: "100.00", currency: "HNL" })).toEqual({});
  });

  it("compares by digits, so a large amount that no number could hold is still judged", () => {
    expect(check({ amount: "9999999999.99" }, { amount: "9999999999.99", currency: "HNL" })).toEqual({});
    expect(check({ amount: "9999999999.99" }, { amount: "9999999999.98", currency: "HNL" })).toEqual({ amount: "amount-above-outstanding" });
  });

  it("refuses a reason shorter than the minimum, longer than the maximum, or with a line break", () => {
    expect(check({ reason: "corto" })).toEqual({ reason: "cash-reason-length" });
    expect(check({ reason: "x".repeat(ADJUSTMENT_REASON_MIN - 1) })).toEqual({ reason: "cash-reason-length" });
    expect(check({ reason: "x".repeat(ADJUSTMENT_REASON_MIN) })).toEqual({});
    expect(check({ reason: "x".repeat(ADJUSTMENT_REASON_MAX) })).toEqual({});
    expect(check({ reason: "x".repeat(ADJUSTMENT_REASON_MAX + 1) })).toEqual({ reason: "cash-reason-length" });
    expect(check({ reason: `${"x".repeat(ADJUSTMENT_REASON_MIN)}\nsegunda línea` })).toEqual({ reason: "cash-reason-control" });
  });

  it("reports both fields when both fail", () => {
    expect(check({ amount: "0", reason: "corto" })).toEqual({ amount: "amount-positive", reason: "cash-reason-length" });
  });
});

describe("which charge is offered the action", () => {
  const active = { status: "ACTIVE", outstanding: OUTSTANDING } as const;

  it("is offered on a charge in force with something outstanding", () => {
    expect(mayOfferAdjustment(active)).toBe(true);
  });

  it("is not offered on a voided charge", () => {
    expect(mayOfferAdjustment({ status: "VOIDED", outstanding: { amount: "0.00", currency: "HNL" } })).toBe(false);
    expect(mayOfferAdjustment({ status: "VOIDED", outstanding: OUTSTANDING })).toBe(false);
  });

  it.each(["0.00", "0", "0.0", "000.00"])("is not offered on a charge that is paid in full (outstanding %s)", (amount) => {
    expect(mayOfferAdjustment({ status: "ACTIVE", outstanding: { amount, currency: "HNL" } })).toBe(false);
  });

  it("is offered on a charge with one cent outstanding", () => {
    expect(mayOfferAdjustment({ status: "ACTIVE", outstanding: { amount: "0.01", currency: "HNL" } })).toBe(true);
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
