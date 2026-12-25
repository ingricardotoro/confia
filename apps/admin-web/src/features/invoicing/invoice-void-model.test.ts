import { describe, expect, it } from "vitest";
import { decidedVoidRequestBody, invoiceBody, invoiceVoidRequestBody, creditNoteSummary } from "../../shared/test-support/invoice-responses.ts";
import {
  INVOICE_VOID_CONFIRMATION_WORD,
  INVOICE_VOID_REASONS,
  invoiceVoidBodyOf,
  mayOfferVoidDecision,
  mayOfferVoidRequest,
  validateInvoiceVoidRequest,
} from "./invoice-void-model.ts";

const TEXT = "La factura se emitió con el receptor equivocado";
const ME = "00000000-0000-4000-8000-0000000000a3";
const ISSUER = "00000000-0000-4000-8000-0000000000a1";

describe("the reasons and the word of the void", () => {
  it("lists the four reasons of the provisional catalog and the word that confirms the approval", () => {
    expect(INVOICE_VOID_REASONS).toEqual(["receiver_data_error", "payment_registered_in_error", "issued_in_error", "other"]);
    expect(INVOICE_VOID_CONFIRMATION_WORD).toBe("ANULAR");
  });
});

describe("what the request form refuses before sending", () => {
  it("accepts a reason of the catalog with a text of 20 to 500 characters", () => {
    expect(validateInvoiceVoidRequest({ reason: "issued_in_error", reasonText: TEXT })).toEqual({});
    expect(validateInvoiceVoidRequest({ reason: "other", reasonText: "x".repeat(20) })).toEqual({});
    expect(validateInvoiceVoidRequest({ reason: "other", reasonText: "x".repeat(500) })).toEqual({});
  });

  it("requires the reason, and a value that is not in the catalog counts as no reason", () => {
    expect(validateInvoiceVoidRequest({ reason: "", reasonText: TEXT })).toEqual({ reason: "required" });
    expect(validateInvoiceVoidRequest({ reason: "invented", reasonText: TEXT })).toEqual({ reason: "required" });
  });

  it("requires the text, and refuses one under 20 or over 500 characters once the border spaces are taken off", () => {
    expect(validateInvoiceVoidRequest({ reason: "other", reasonText: "" })).toEqual({ reasonText: "required" });
    expect(validateInvoiceVoidRequest({ reason: "other", reasonText: "   " })).toEqual({ reasonText: "required" });
    expect(validateInvoiceVoidRequest({ reason: "other", reasonText: "x".repeat(19) })).toEqual({ reasonText: "cash-reason-length" });
    expect(validateInvoiceVoidRequest({ reason: "other", reasonText: `  ${"x".repeat(19)}  ` })).toEqual({ reasonText: "cash-reason-length" });
    expect(validateInvoiceVoidRequest({ reason: "other", reasonText: "x".repeat(501) })).toEqual({ reasonText: "cash-reason-length" });
  });

  it("counts an emoji once, like the server counts code points", () => {
    expect(validateInvoiceVoidRequest({ reason: "other", reasonText: "😀".repeat(20) })).toEqual({});
  });

  it("refuses a control character", () => {
    expect(validateInvoiceVoidRequest({ reason: "other", reasonText: `${"x".repeat(25)}\u0007` })).toEqual({ reasonText: "cash-reason-control" });
  });

  it("builds the body with the text stripped of its border spaces", () => {
    expect(invoiceVoidBodyOf({ reason: "issued_in_error", reasonText: `  ${TEXT}  ` })).toEqual({ reason: "issued_in_error", reasonText: TEXT });
  });
});

describe("who is offered the request and the decision", () => {
  const issued = invoiceBody({ status: "issued" });

  it("offers the request on an issued invoice with no credit note and no pending request", () => {
    expect(mayOfferVoidRequest(issued)).toBe(true);
    expect(mayOfferVoidRequest({ ...issued, voidRequest: decidedVoidRequestBody("REJECTED") })).toBe(true);
    expect(mayOfferVoidRequest({ ...issued, voidRequest: invoiceVoidRequestBody({ status: "EXPIRED" }) })).toBe(true);
  });

  it("offers nothing on a voided or credited invoice, with credit notes, or with a pending request", () => {
    expect(mayOfferVoidRequest(invoiceBody({ status: "voided" }))).toBe(false);
    expect(mayOfferVoidRequest(invoiceBody({ status: "credited" }))).toBe(false);
    expect(mayOfferVoidRequest({ ...issued, creditNotes: [creditNoteSummary()] })).toBe(false);
    expect(mayOfferVoidRequest({ ...issued, voidRequest: invoiceVoidRequestBody() })).toBe(false);
  });

  it("offers the decision on a pending request to anyone but who asked and who issued the invoice", () => {
    const pending = invoiceVoidRequestBody({ requestedBy: ME, issuedBy: ISSUER });
    expect(mayOfferVoidDecision(pending, "00000000-0000-4000-8000-0000000000a9")).toBe(true);
    expect(mayOfferVoidDecision(pending, ME)).toBe(false);
    expect(mayOfferVoidDecision(pending, ISSUER)).toBe(false);
  });

  it("offers the decision when the session does not say who the person is, because the server refuses it anyway", () => {
    expect(mayOfferVoidDecision(invoiceVoidRequestBody(), undefined)).toBe(true);
  });

  it("offers no decision on a request that is not pending", () => {
    expect(mayOfferVoidDecision(decidedVoidRequestBody("APPROVED"), "00000000-0000-4000-8000-0000000000a9")).toBe(false);
    expect(mayOfferVoidDecision(invoiceVoidRequestBody({ status: "EXPIRED" }), "00000000-0000-4000-8000-0000000000a9")).toBe(false);
  });
});
