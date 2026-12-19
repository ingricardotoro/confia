import { describe, expect, it } from "vitest";
import { CAI_APPROVER, CAI_REGISTRANT, caiRange } from "../../test/contract-responses.ts";
import { mayOfferActivation, mayOfferSuspension } from "./cai-range-model.ts";

describe("who is offered Activar", () => {
  it("offers it on a pending range to an account that did not register it", () => {
    expect(mayOfferActivation(caiRange({ status: "pending", registeredBy: CAI_REGISTRANT }), CAI_APPROVER)).toBe(true);
  });

  it("never offers it to the account that registered the range", () => {
    expect(mayOfferActivation(caiRange({ status: "pending", registeredBy: CAI_REGISTRANT }), CAI_REGISTRANT)).toBe(false);
  });

  it("offers it when the session does not say who the account is, and leaves the refusal to the server", () => {
    expect(mayOfferActivation(caiRange({ status: "pending" }), undefined)).toBe(true);
  });

  it.each(["active", "exhausted", "expired", "suspended"] as const)("never offers it on a %s range", (status) => {
    expect(mayOfferActivation(caiRange({ status }), CAI_APPROVER)).toBe(false);
  });
});

describe("when Suspender is offered", () => {
  it.each(["pending", "active"] as const)("offers it on a %s range", (status) => {
    expect(mayOfferSuspension(caiRange({ status }))).toBe(true);
  });

  it.each(["exhausted", "expired", "suspended"] as const)("does not offer it on a %s range", (status) => {
    expect(mayOfferSuspension(caiRange({ status }))).toBe(false);
  });
});
