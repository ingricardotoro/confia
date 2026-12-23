import { describe, expect, it } from "vitest";
import { REVERSAL_CONFIRMATION_WORD, isPendingReversal, mayOfferReversal, mayOfferReversalDecision, reasonLength, reversalReasonOf } from "./reversal-model.ts";

const ME = "00000000-0000-4000-8000-0000000000a1";
const OTHER = "00000000-0000-4000-8000-0000000000a2";
const IN_FORCE = { id: "r", status: "PENDING", requestedAt: "x", requestedBy: ME, expiresAt: "y" } as const;

describe("the reversal model", () => {
  it("asks for the word REVERSAR, as the interaction patterns fix it", () => {
    expect(REVERSAL_CONFIRMATION_WORD).toBe("REVERSAR");
  });

  it.each([
    ["19 characters", "a".repeat(19), "cash-reason-length"],
    ["20 characters", "a".repeat(20), undefined],
    ["500 characters", "a".repeat(500), undefined],
    ["501 characters", "a".repeat(501), "cash-reason-length"],
    ["blank", "     ", "required"],
    ["20 characters once the border spaces are stripped", `  ${"a".repeat(19)}  `, "cash-reason-length"],
  ] as const)("judges a reason of %s", (_name, text, reason) => {
    expect(reversalReasonOf(text)).toBe(reason);
  });

  it("counts the characters the server counts: an emoji is one", () => {
    expect(reasonLength(` ${"a".repeat(19)}😀 `)).toBe(20);
  });

  it.each([
    ["confirmed with no request in force", "confirmed", undefined, true],
    ["confirmed with a pending request", "confirmed", IN_FORCE, false],
    ["declared", "declared", undefined, false],
    ["rejected", "rejected", undefined, false],
    ["reversed", "reversed", undefined, false],
  ] as const)("offers the request of a reversal on a payment that is %s: %s", (_name, status, reversal, offered) => {
    expect(mayOfferReversal({ status, reversal, method: "CASH" })).toBe(offered);
  });

  it("does not offer the request of a reversal on the credit a credit note left, which the database refuses", () => {
    expect(mayOfferReversal({ status: "confirmed", reversal: undefined, method: "CREDIT_NOTE" })).toBe(false);
  });

  it("offers the decision only on a pending request made by another account", () => {
    expect(mayOfferReversalDecision({ status: "PENDING", requestedBy: OTHER }, ME)).toBe(true);
    expect(mayOfferReversalDecision({ status: "PENDING", requestedBy: ME }, ME)).toBe(false);
    for (const status of ["APPROVED", "REJECTED", "EXPIRED"] as const) expect(mayOfferReversalDecision({ status, requestedBy: OTHER }, ME)).toBe(false);
  });

  it("offers the decision when the session does not say who the person is, and the server refuses the requester", () => {
    expect(mayOfferReversalDecision({ status: "PENDING", requestedBy: ME }, undefined)).toBe(true);
  });

  it("knows whether the request in force waits", () => {
    expect(isPendingReversal(IN_FORCE)).toBe(true);
    expect(isPendingReversal({ ...IN_FORCE, status: "APPROVED" })).toBe(false);
    expect(isPendingReversal(undefined)).toBe(false);
  });
});
