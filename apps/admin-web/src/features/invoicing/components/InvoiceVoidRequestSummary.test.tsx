import { screen, within } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { decidedVoidRequestBody, invoiceVoidRequestBody } from "../../../shared/test-support/invoice-responses.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { InvoiceVoidRequestSummary } from "./InvoiceVoidRequestSummary.tsx";

// States. AW57, AW58: the data of a void request rendered with props alone. Loading, error and empty do not apply: the container decides them before drawing it. Success: the
// reason of the catalog, the words of the person as text, who asked and when, until when it can be decided and, when there is one, the decision with who took it and when.
describe("InvoiceVoidRequestSummary", () => {
  it("AW57: shows the reason in words, the explanation, the account that asked and the instants, with no decision for a pending request", () => {
    renderWithAdminI18n(<InvoiceVoidRequestSummary request={invoiceVoidRequestBody()} isRequester={false} label="Datos" />);

    const data = within(screen.getByLabelText("Datos"));
    expect(data.getByText("Factura emitida por error")).toBeInTheDocument();
    expect(data.getByText("La factura se emitió con el receptor equivocado")).toBeInTheDocument();
    expect(data.getByText("00000000-0000-4000-8000-0000000000a3")).toBeInTheDocument();
    expect(data.queryByText("Decisión")).not.toBeInTheDocument();
  });

  it("AW57: says «Usted» when the person looking is who asked, and shows the invoice number when asked to", () => {
    renderWithAdminI18n(<InvoiceVoidRequestSummary request={invoiceVoidRequestBody()} isRequester label="Datos" withInvoice />);

    expect(screen.getByText("Usted")).toBeInTheDocument();
    expect(screen.getByText("001-002-01-00000007")).toBeInTheDocument();
  });

  it("AW57: shows the decision, who took it and when, once decided", () => {
    renderWithAdminI18n(<InvoiceVoidRequestSummary request={decidedVoidRequestBody("APPROVED")} isRequester={false} label="Datos" />);

    expect(screen.getByText("Decisión")).toBeInTheDocument();
    expect(screen.getByText("Aprobada")).toBeInTheDocument();
    expect(screen.getByText("00000000-0000-4000-8000-0000000000a2")).toBeInTheDocument();
  });

  it("AW57: shows the words of the person as text and never as markup", () => {
    renderWithAdminI18n(<InvoiceVoidRequestSummary request={invoiceVoidRequestBody({ reasonText: "<b>negrita</b> en el motivo escrito" })} isRequester={false} label="Datos" />);

    expect(screen.getByText("<b>negrita</b> en el motivo escrito")).toBeInTheDocument();
  });
});
