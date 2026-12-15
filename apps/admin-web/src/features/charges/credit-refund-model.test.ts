import { describe, expect, it } from "vitest";
import { creditRefund } from "../../test/contract-responses.ts";
import {
  deliveryBodyOf,
  mayOfferRefundCancel,
  mayOfferRefundDecision,
  mayOfferRefundDelivery,
  refundBodyOf,
  validateDelivery,
  validateRefund,
} from "./credit-refund-model.ts";

// The model of the request of a refund: the body that travels (the amount as the text typed, never a number), what is refused before sending, and who is
// offered each action. Whether the credit reaches the amount, or the guardian is a current one, is never judged here.
const STUDENT = "00000000-0000-4000-8000-000000005001";
const GUARDIAN = "00000000-0000-4000-8000-000000006001";
const REASON = "La familia pidió que se devuelva el saldo a favor.";
const VALID = { guardian: GUARDIAN, method: "CASH", amount: "300.00", reason: REASON };

describe("the body of a refund request", () => {
  it("carries the amount as the text typed in the currency of the credit, the method, and the reason without the spaces at its borders", () => {
    expect(refundBodyOf({ ...VALID, method: "BANK_TRANSFER", amount: "300.5", reason: `  ${REASON} ` }, STUDENT, "HNL")).toEqual({
      studentId: STUDENT,
      guardianId: GUARDIAN,
      method: "BANK_TRANSFER",
      amount: { amount: "300.5", currency: "HNL" },
      reason: REASON,
    });
  });
});

describe("the validation of a refund request", () => {
  it("accepts a request the schema and the checks of the characters accept, whatever the size of the amount", () => {
    expect(validateRefund(VALID, STUDENT, "HNL")).toEqual({});
    expect(validateRefund({ ...VALID, amount: "9999999999.99" }, STUDENT, "HNL")).toEqual({});
  });

  it.each([
    ["", "required"],
    ["0", "amount-positive"],
    ["0.00", "amount-positive"],
    ["-5", "amount-positive"],
    ["12.345", "amount-format"],
    ["1,000.00", "amount-format"],
  ] as const)("refuses the amount %j as %s", (amount, reason) => {
    expect(validateRefund({ ...VALID, amount }, STUDENT, "HNL").amount).toBe(reason);
  });

  it("asks for the guardian and the method", () => {
    expect(validateRefund({ ...VALID, guardian: "", method: "" }, STUDENT, "HNL")).toMatchObject({ guardian: "required", method: "required" });
  });

  it.each([
    ["", "required"],
    ["corto", "cash-reason-length"],
    ["x".repeat(501), "cash-reason-length"],
    [`${REASON}\n${REASON}`, "cash-reason-control"],
  ] as const)("refuses the reason %j as %s", (reason, expected) => {
    expect(validateRefund({ ...VALID, reason }, STUDENT, "HNL").reason).toBe(expected);
  });
});

describe("the delivery by transfer", () => {
  it("sends the bank and the reference without the spaces at their borders", () => {
    expect(deliveryBodyOf({ bankName: "  Banco Atlántida ", reference: " TRF-001234 " })).toEqual({ bankName: "Banco Atlántida", reference: "TRF-001234" });
  });

  it("asks for both, and bounds them like the server", () => {
    expect(validateDelivery({ bankName: "Banco Atlántida", reference: "TRF-001234" })).toEqual({});
    expect(validateDelivery({ bankName: " ", reference: "" })).toEqual({ bankName: "required", reference: "required" });
    expect(validateDelivery({ bankName: "b".repeat(81), reference: "abc" })).toEqual({ bankName: "too-long", reference: "reference-length" });
    expect(validateDelivery({ bankName: "b", reference: "r".repeat(41) }).reference).toBe("reference-length");
  });
});

describe("who is offered what", () => {
  const ME = "00000000-0000-4000-8000-0000000000a1";
  const OTHER = "00000000-0000-4000-8000-0000000000c9";

  it("offers Approve and Reject on a pending request that the account did not make, and when the account is not known", () => {
    expect(mayOfferRefundDecision(creditRefund({ requestedBy: OTHER }), ME)).toBe(true);
    expect(mayOfferRefundDecision(creditRefund({ requestedBy: ME }), ME)).toBe(false);
    expect(mayOfferRefundDecision(creditRefund({ requestedBy: ME }), undefined)).toBe(true);
    expect(mayOfferRefundDecision(creditRefund({ status: "APPROVED" }), ME)).toBe(false);
  });

  it("offers Cancel only on an approved refund, whoever asked for it", () => {
    expect(mayOfferRefundCancel(creditRefund({ status: "APPROVED" }))).toBe(true);
    for (const status of ["PENDING", "REJECTED", "EXPIRED", "CANCELLED", "DELIVERED"] as const) expect(mayOfferRefundCancel(creditRefund({ status }))).toBe(false);
  });

  it("offers the delivery of cash to a cashier and the one of a transfer to whoever registers payments, only once approved", () => {
    const only = (permission: string) => (asked: string): boolean => asked === permission;
    expect(mayOfferRefundDelivery(creditRefund({ status: "APPROVED", method: "CASH" }), only("cashbox:create"))).toBe(true);
    expect(mayOfferRefundDelivery(creditRefund({ status: "APPROVED", method: "CASH" }), only("payments:create"))).toBe(false);
    expect(mayOfferRefundDelivery(creditRefund({ status: "APPROVED", method: "BANK_TRANSFER" }), only("payments:create"))).toBe(true);
    expect(mayOfferRefundDelivery(creditRefund({ status: "APPROVED", method: "BANK_TRANSFER" }), only("cashbox:create"))).toBe(false);
    expect(mayOfferRefundDelivery(creditRefund({ status: "PENDING", method: "CASH" }), only("cashbox:create"))).toBe(false);
    expect(mayOfferRefundDelivery(creditRefund({ status: "DELIVERED", method: "CASH" }), only("cashbox:create"))).toBe(false);
  });
});
