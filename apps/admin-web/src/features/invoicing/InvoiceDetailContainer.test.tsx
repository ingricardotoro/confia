import { screen, waitFor, within } from "@testing-library/react";
import { createRoute } from "@tanstack/react-router";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";
import { problem } from "../../test/contract-responses.ts";
import { installMswServer, requests, route } from "../../test/msw-server.ts";
import { renderFeature } from "../../test/render-feature.tsx";
import { invoiceBody, invoiceLine, invoiceRecord } from "../../shared/test-support/invoice-responses.ts";
import { requiredPermissionFor } from "../../shared/permissions/route-permissions.ts";
import type { FeatureModule } from "../../shared/navigation/navigation-entry.ts";
import { InvoiceDetailContainer } from "./InvoiceDetailContainer.tsx";
import { invoicingFeature } from "./feature.tsx";

// One invoice over the real route, the real query layer and the real transport: every datum the server holds (the full number, the CAI, the authorized
// range and its deadline, the instant in Honduras time, the issuer, the receiver without any RTN, the lines and the totals exactly as sent, the payment it
// came from and the content hash), the provisional format said in words, the notice of an invoice just issued, who may open the route, and every state of the load.
// The invoice here is fictitious.
installMswServer();

const ID = "00000000-0000-4000-8000-0000000e0001";
const PAYMENT_ID = "00000000-0000-4000-8000-0000000d0001";
const INVOICE = `/api/v1/invoicing/invoices/${ID}`;
const PATH = `/invoicing/invoices/${ID}`;
const TIMEOUT = { timeout: 10_000 };
const NUMBER = "001-002-01-00000007";

const exempt = invoiceLine({
  chargeId: "00000000-0000-4000-8000-000000c10002",
  lineNumber: 2,
  description: "Matrícula 2026",
  quantity: 1,
  unitPrice: { amount: "500.00", currency: "HNL" },
  discountAmount: { amount: "50.00", currency: "HNL" },
  taxRatePercent: null,
  taxAmount: { amount: "0.00", currency: "HNL" },
  lineTotal: { amount: "450.00", currency: "HNL" },
});
const invoice = (override = {}) =>
  invoiceBody({
    id: ID,
    number: NUMBER,
    sequenceNumber: 7,
    paymentId: PAYMENT_ID,
    lines: [invoiceLine(), exempt],
    subtotal: { amount: "1500.00", currency: "HNL" },
    discountTotal: { amount: "50.00", currency: "HNL" },
    taxTotal: { amount: "150.00", currency: "HNL" },
    grandTotal: { amount: "1600.00", currency: "HNL" },
    ...override,
  });

async function open(first = invoice(), permissions?: readonly string[]) {
  route("get", INVOICE, invoiceRecord(first));
  const rendered = renderFeature(invoicingFeature, PATH, permissions === undefined ? {} : { permissions });
  await screen.findByRole("heading", { level: 2, name: NUMBER }, TIMEOUT);
  return rendered;
}

describe("the data of an invoice", () => {
  it("shows the number, the CAI, the authorized range, the deadline, the issue instant in Honduras time and the content hash as the server sent them", async () => {
    await open(invoice({ issuedAt: "2026-11-20T03:30:00Z", authorizedFrom: 1, authorizedTo: 1000, issuanceDeadline: "2027-03-31", cai: "G7H8J9-K1L2M3" }));

    const summary = within(screen.getByLabelText("Datos de la factura"));
    expect(summary.getByText(NUMBER)).toBeInTheDocument();
    expect(summary.getByText("G7H8J9-K1L2M3")).toBeInTheDocument();
    expect(summary.getByText("1 a 1,000")).toBeInTheDocument();
    expect(summary.getByText("31 mar 2027")).toBeInTheDocument();
    // 03:30 UTC is 21:30 of the day before in Honduras (UTC-6, no daylight saving time).
    expect(summary.getByText(/19 nov 2026/)).toBeInTheDocument();
    expect(summary.getByText("a3f1c0de9b7a4d5e8f60123456789abcdef0123456789abcdef0123456789abc")).toBeInTheDocument();
    expect(summary.getByText("Emitida")).toBeInTheDocument();
  });

  it("shows the issuer with its name, RTN and address", async () => {
    await open();

    const issuer = within(screen.getByLabelText("Datos del emisor"));
    expect(issuer.getByText("Colegio Ejemplo")).toBeInTheDocument();
    expect(issuer.getByText("08011999000001")).toBeInTheDocument();
    expect(issuer.getByText("Barrio Ejemplo, Tegucigalpa")).toBeInTheDocument();
  });

  it("shows the receiver by name and only says whether an RTN exists, never the RTN", async () => {
    await open(invoice({ receiverName: "Rosa Elena Ejemplo Discua", receiverHasRtn: true }));

    const receiver = within(screen.getByLabelText("Datos del receptor"));
    expect(receiver.getByText("Rosa Elena Ejemplo Discua")).toBeInTheDocument();
    expect(receiver.getByText("Registrado en la factura (no se muestra aquí)")).toBeInTheDocument();
    expect(receiver.queryByText(/\d{13,14}/)).not.toBeInTheDocument();
  });

  it("says that the receiver has no RTN when the invoice has none", async () => {
    await open(invoice({ receiverHasRtn: false }));

    expect(within(screen.getByLabelText("Datos del receptor")).getByText("Sin RTN")).toBeInTheDocument();
  });

  it("shows every line with its quantity, unit price, discount, tax rate or Exento, tax and total, exactly as sent and with two decimals", async () => {
    await open();

    const lines = screen.getByRole("table", { name: "Líneas de la factura" });
    const taxed = within(within(lines).getByRole("row", { name: /Mensualidad 2026-11/ }));
    expect(taxed.getByText("1")).toBeInTheDocument();
    expect(taxed.getByText("15.0000 %")).toBeInTheDocument();
    expect(taxed.getAllByText(/1,000\.00/).length).toBeGreaterThan(0);
    expect(taxed.getAllByText(/150\.00/).length).toBeGreaterThan(0);
    expect(taxed.getAllByText(/1,150\.00/).length).toBeGreaterThan(0);
    const free = within(within(lines).getByRole("row", { name: /Matrícula 2026/ }));
    expect(free.getByText("Exento")).toBeInTheDocument();
    expect(free.getAllByText(/50\.00/).length).toBeGreaterThan(0);
    expect(free.getAllByText(/450\.00/).length).toBeGreaterThan(0);
  });

  it("shows the subtotal, the discount, the tax and the grand total with their currency, as the server computed them", async () => {
    await open();

    const totals = within(screen.getByLabelText("Totales de la factura"));
    expect(totals.getAllByText(/1,500\.00/).length).toBeGreaterThan(0);
    expect(totals.getAllByText(/50\.00/).length).toBeGreaterThan(0);
    expect(totals.getAllByText(/150\.00/).length).toBeGreaterThan(0);
    expect(totals.getAllByText(/1,600\.00/).length).toBeGreaterThan(0);
    expect(totals.getAllByText(/L/).length).toBeGreaterThan(0);
  });

  it("shows an amount in dollars with its own currency, not as lempiras", async () => {
    await open(invoice({ grandTotal: { amount: "40.00", currency: "USD" }, subtotal: { amount: "40.00", currency: "USD" }, discountTotal: { amount: "0.00", currency: "USD" }, taxTotal: { amount: "0.00", currency: "USD" }, lines: [invoiceLine({ unitPrice: { amount: "40.00", currency: "USD" }, discountAmount: { amount: "0.00", currency: "USD" }, taxAmount: { amount: "0.00", currency: "USD" }, lineTotal: { amount: "40.00", currency: "USD" }, taxRatePercent: null })] }));

    expect(within(screen.getByLabelText("Totales de la factura")).getAllByText(/40\.00/).length).toBeGreaterThan(0);
    expect(within(screen.getByLabelText("Totales de la factura")).queryByText(/L\s?40\.00/)).not.toBeInTheDocument();
  });

  it("links to the payment it came from", async () => {
    const user = userEvent.setup();
    const { router } = await open();

    await user.click(screen.getByRole("button", { name: "Ver el pago de origen" }));

    await waitFor(() => {
      expect(router.state.location.pathname).toBe(`/payments/${PAYMENT_ID}`);
    });
  });

  it("says in words that the fiscal format is provisional until the accountant validates it", async () => {
    await open();

    expect(screen.getByText("Formato fiscal provisional")).toBeInTheDocument();
    expect(screen.getByText(/es provisional hasta que el contador lo valide/)).toBeInTheDocument();
  });

  it("asks nothing but the invoice itself: no write and no Idempotency-Key", async () => {
    await open();

    expect(requests().every((sent) => sent.method === "GET")).toBe(true);
  });
});

describe("an invoice opened by its address", () => {
  it("does not say that it was just issued: that is only said to whoever arrives from the issuance", async () => {
    await open();

    expect(screen.queryByText(/Se emitió la factura/)).not.toBeInTheDocument();
  });

  it("says that it was just issued, with its number, to whoever arrives from the issuance", async () => {
    route("get", INVOICE, invoiceRecord(invoice()));
    const arrived: FeatureModule = {
      ...invoicingFeature,
      createRoutes: (parent) => [createRoute({ getParentRoute: () => parent, path: "/arrived", component: () => <InvoiceDetailContainer invoiceId={ID} issued /> })],
    };
    renderFeature(arrived, "/arrived");

    expect(await screen.findByText(`Se emitió la factura ${NUMBER}. Quedó registrada con su número y ya no se puede editar ni borrar.`, {}, TIMEOUT)).toBeInTheDocument();
  });
});

describe("who may open an invoice", () => {
  it("needs invoicing:read, the permission of the area, and nothing more: it is read only", () => {
    const guards = invoicingFeature.routePermissions ?? [];

    expect(requiredPermissionFor(`/invoicing/invoices/${ID}`, guards)).toBe("invoicing:read");
  });

  it("shows it to a session that holds only invoicing:read, and offers no write", async () => {
    await open(invoice(), ["invoicing:read"]);

    expect(screen.getByLabelText("Totales de la factura")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Anular|Emitir|Editar|Eliminar/ })).not.toBeInTheDocument();
  });
});

describe("the states of the load of an invoice", () => {
  it("shows the loading state with the shape of the page", async () => {
    route("get", INVOICE, invoiceRecord(invoice()));
    renderFeature(invoicingFeature, PATH);

    expect(await screen.findByRole("region", { name: "Factura" }, TIMEOUT)).toHaveAttribute("aria-busy", "true");
  });

  it("shows the error state with the trace id and loads the invoice on retry", async () => {
    const user = userEvent.setup();
    route("get", INVOICE, problem("internal-error", 500, { traceId: "01J8Z4K2QF9P0X" }), invoiceRecord(invoice()));
    renderFeature(invoicingFeature, PATH);

    expect(await screen.findByText("No se pudo cargar la factura", {}, TIMEOUT)).toBeInTheDocument();
    expect(screen.getByText(/Identificador para soporte: 01J8Z4K2QF9P0X/)).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Reintentar" }));

    expect(await screen.findByRole("heading", { level: 2, name: NUMBER }, TIMEOUT)).toBeInTheDocument();
  });

  it("says that the invoice was not found, with the way back, and offers no retry", async () => {
    route("get", INVOICE, problem("resource-not-found", 404));
    renderFeature(invoicingFeature, PATH);

    expect(await screen.findByText("No encontramos esta factura", {}, TIMEOUT)).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Volver a los pagos" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Reintentar" })).not.toBeInTheDocument();
  });

  it("says that the session has no access when the server answers 403", async () => {
    route("get", INVOICE, problem("forbidden", 403));
    renderFeature(invoicingFeature, PATH);

    expect(await screen.findByText("No tiene acceso a las facturas", {}, TIMEOUT)).toBeInTheDocument();
  });
});
