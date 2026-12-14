import { describe, expect, it } from "vitest";
import { creditTransfer } from "../../test/contract-responses.ts";
import { mayOfferTransferDecision, transferBodyOf, validateTransfer } from "./credit-transfer-model.ts";

// The model of the request of a transfer: the body that travels (the amount as the text typed, never a number), what is refused before sending, and who is
// offered the decision. Whether the credit or the debt reaches the amount is never judged here.
const FROM = "00000000-0000-4000-8000-000000005001";
const TO = "00000000-0000-4000-8000-000000005002";
const REASON = "El hermano tiene una deuda abierta y la familia lo pidió.";
const VALID = { sibling: TO, amount: "300.00", reason: REASON };

describe("the body of a transfer request", () => {
  it("carries the amount as the text typed in the currency of the credit, and the reason without the spaces at its borders", () => {
    expect(transferBodyOf({ ...VALID, amount: "300.5", reason: `  ${REASON} ` }, FROM, "HNL")).toEqual({
      fromStudentId: FROM,
      toStudentId: TO,
      amount: { amount: "300.5", currency: "HNL" },
      reason: REASON,
    });
  });
});

describe("the validation of a transfer request", () => {
  it("accepts a request the schema and the checks of the characters accept, whatever the size of the amount", () => {
    expect(validateTransfer(VALID, FROM, "HNL")).toEqual({});
    expect(validateTransfer({ ...VALID, amount: "9999999999.99" }, FROM, "HNL")).toEqual({});
  });

  it.each([
    ["", "required"],
    ["0", "amount-positive"],
    ["0.00", "amount-positive"],
    ["-5", "amount-positive"],
    ["12.345", "amount-format"],
    ["1,000.00", "amount-format"],
    ["abc", "amount-format"],
  ] as const)("refuses the amount %j as %s", (amount, reason) => {
    expect(validateTransfer({ ...VALID, amount }, FROM, "HNL").amount).toBe(reason);
  });

  it("asks for the sibling and for a reason of 20 to 500 characters with no control characters", () => {
    expect(validateTransfer({ ...VALID, sibling: "" }, FROM, "HNL").sibling).toBe("required");
    expect(validateTransfer({ ...VALID, reason: "" }, FROM, "HNL").reason).toBe("required");
    expect(validateTransfer({ ...VALID, reason: "demasiado corto" }, FROM, "HNL").reason).toBe("cash-reason-length");
    expect(validateTransfer({ ...VALID, reason: "a".repeat(501) }, FROM, "HNL").reason).toBe("cash-reason-length");
    expect(validateTransfer({ ...VALID, reason: `${REASON}\u0007` }, FROM, "HNL").reason).toBe("cash-reason-control");
  });
});

describe("who is offered the decision", () => {
  const ME = "00000000-0000-4000-8000-0000000000a1";

  it("offers it on a pending request that someone else made, and not on the one the account made or one already decided", () => {
    expect(mayOfferTransferDecision(creditTransfer(), ME)).toBe(true);
    expect(mayOfferTransferDecision(creditTransfer({ requestedBy: ME }), ME)).toBe(false);
    expect(mayOfferTransferDecision(creditTransfer({ status: "APPROVED" }), ME)).toBe(false);
    expect(mayOfferTransferDecision(creditTransfer({ status: "EXPIRED" }), ME)).toBe(false);
  });

  it("offers it while the account is not known: the server refuses the requester anyway", () => {
    expect(mayOfferTransferDecision(creditTransfer(), undefined)).toBe(true);
  });
});
