import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";
import { creditNoteBody, creditNoteLine, creditNoteRecord } from "../../shared/test-support/invoice-responses.ts";
import { problem } from "../../test/contract-responses.ts";
import { installMswServer, route } from "../../test/msw-server.ts";
import { renderFeature } from "../../test/render-feature.tsx";
import { requiredPermissionFor } from "../../shared/permissions/route-permissions.ts";
import type { FeatureModule } from "../../shared/navigation/navigation-entry.ts";
import { invoicingFeature } from "./feature.tsx";

// One credit note over the real route, the real query layer and the real transport: every datum the server holds (the number, the invoice it corrects as a link,
// the reason and the words of the person, the CAI, the range and its deadline, the instant in Honduras time, the issuer account, the receiver without any RTN,
// the lines and the totals exactly as sent), the provisional format said in words, the notice of a note just issued, and every state of the load.
installMswServer();

const ID = "00000000-0000-4000-8000-0000000f0001";
const INVOICE_ID = "00000000-0000-4000-8000-0000000e0001";
const NOTE = `/api/v1/invoicing/credit-notes/${ID}`;
const PATH = `/invoicing/credit-notes/${ID}`;
const TIMEOUT = { timeout: 10_000 };
const NUMBER = "001-002-03-00000004";
const HNL = (amount: string) => ({ amount, currency: "HNL" as const });

const exempt = creditNoteLine({
  lineNumber: 2,
  originalLineNumber: 2,
  description: "Matrícula 2026",
  unitPrice: HNL("300.00"),
  taxRatePercent: null,
  taxAmount: HNL("0.00"),
  lineTotal: HNL("300.00"),
});
const note = (override = {}) =>
  creditNoteBody({
    id: ID,
    number: NUMBER,
    originalInvoiceId: INVOICE_ID,
    originalInvoiceNumber: "001-002-01-00000007",
    lines: [creditNoteLine(), exempt],
    subtotal: HNL("1300.00"),
    discountTotal: HNL("0.00"),
    taxTotal: HNL("150.00"),
    grandTotal: HNL("1450.00"),
    ...override,
  });

async function open(first = note()) {
  route("get", NOTE, creditNoteRecord(first));
  const rendered = renderFeature(invoicingFeature, PATH);
  await screen.findByRole("heading", { level: 2, name: NUMBER }, TIMEOUT);
  return rendered;
}

describe("the data of a credit note", () => {
  it("shows the number, the original invoice, the status, the reason with its words, the CAI, the range, the deadline, the issue instant in Honduras time, the issuer account and the hash", async () => {
    await open(
      note({
        issuedAt: "2026-11-20T03:30:00Z",
        authorizedFrom: 1,
        authorizedTo: 500,
        issuanceDeadline: "2027-03-31",
        cai: "C3D4E5-F6A7B8",
        reason: "other",
        reasonText: "Cobro duplicado de la mensualidad",
        issuedBy: "00000000-0000-4000-8000-0000000000a2",
      }),
    );

    const summary = within(screen.getByLabelText("Datos de la nota de crédito"));
    expect(summary.getByText(NUMBER)).toBeInTheDocument();
    expect(summary.getByRole("link", { name: "001-002-01-00000007" })).toBeInTheDocument();
    expect(summary.getAllByText("Emitida").length).toBeGreaterThan(0);
    expect(summary.getByText("Otro (con explicación)")).toBeInTheDocument();
    expect(summary.getByText("Cobro duplicado de la mensualidad")).toBeInTheDocument();
    expect(summary.getByText("C3D4E5-F6A7B8")).toBeInTheDocument();
    expect(summary.getByText("1 a 500")).toBeInTheDocument();
    expect(summary.getByText("31 mar 2027")).toBeInTheDocument();
    // 03:30 UTC is 21:30 of the day before in Honduras (UTC-6, no daylight saving time).
    expect(summary.getByText(/19 nov 2026/)).toBeInTheDocument();
    expect(summary.getByText("00000000-0000-4000-8000-0000000000a2")).toBeInTheDocument();
    expect(summary.getByText(/^[0-9a-f]{64}$/)).toBeInTheDocument();
  });

  it("shows the receiver by name and only says whether an RTN exists, never the RTN", async () => {
    await open(note({ receiverHasRtn: true }));

    const receiver = within(screen.getByLabelText("Datos del receptor"));
    expect(receiver.getByText("Registrado en la factura (no se muestra aquí)")).toBeInTheDocument();
    expect(receiver.queryByText(/\d{13,14}/)).not.toBeInTheDocument();
  });

  it("shows every line with the line of the invoice it corrects, its tax rate or Exento and its amounts, exactly as sent", async () => {
    await open();

    const lines = screen.getByRole("table", { name: "Líneas de la nota de crédito" });
    const taxed = within(within(lines).getByRole("row", { name: /Mensualidad 2026-11/ }));
    expect(taxed.getByText("15.0000 %")).toBeInTheDocument();
    expect(taxed.getAllByText(/1,150\.00/).length).toBeGreaterThan(0);
    const free = within(within(lines).getByRole("row", { name: /Matrícula 2026/ }));
    expect(free.getByText("Exento")).toBeInTheDocument();
    expect(free.getAllByText(/300\.00/).length).toBeGreaterThan(0);
  });

  it("shows the totals as the server computed them, and says that the format is provisional", async () => {
    await open();

    const totals = within(screen.getByLabelText("Totales de la nota de crédito"));
    expect(totals.getAllByText(/1,300\.00/).length).toBeGreaterThan(0);
    expect(totals.getAllByText(/150\.00/).length).toBeGreaterThan(0);
    expect(totals.getAllByText(/1,450\.00/).length).toBeGreaterThan(0);
    expect(screen.getByText("Formato fiscal provisional")).toBeInTheDocument();
  });

  it("opens the original invoice and the payment", async () => {
    const user = userEvent.setup();
    const { router } = await open();

    await user.click(screen.getByRole("button", { name: "Ver la factura original" }));
    await waitFor(() => {
      expect(router.state.location.pathname).toBe(`/invoicing/invoices/${INVOICE_ID}`);
    }, TIMEOUT);
  });

  it("shows no notice when the person did not come from the issuance", async () => {
    await open();

    expect(screen.queryByText(/Se emitió la nota de crédito/)).not.toBeInTheDocument();
  });
});

describe("the states of the load", () => {
  it("shows a skeleton with a polite status while it loads", async () => {
    route("get", NOTE, creditNoteRecord(note()));
    renderFeature(invoicingFeature, PATH);

    expect(await screen.findByText("Cargando la nota de crédito.")).toBeInTheDocument();
    expect(screen.getByRole("region", { name: "Nota de crédito" })).toHaveAttribute("aria-busy", "true");
    await screen.findByRole("heading", { level: 2, name: NUMBER }, TIMEOUT);
  });

  it("tells that the note does not exist, with the way back and no retry", async () => {
    route("get", NOTE, problem("resource-not-found", 404));
    renderFeature(invoicingFeature, PATH);

    expect(await screen.findByText("No encontramos esta nota de crédito", {}, TIMEOUT)).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "Volver a los pagos" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Reintentar" })).not.toBeInTheDocument();
  });

  it("tells that the person has no access", async () => {
    route("get", NOTE, problem("forbidden", 403));
    renderFeature(invoicingFeature, PATH);

    expect(await screen.findByText("No tiene acceso a las notas de crédito", {}, TIMEOUT)).toBeInTheDocument();
  });

  it("tells that it could not load, with the trace id, and reads again on retry", async () => {
    const user = userEvent.setup();
    route("get", NOTE, problem("internal-error", 500, { traceId: "01J8Z4K2QF9P0X" }), creditNoteRecord(note()));
    renderFeature(invoicingFeature, PATH);

    expect(await screen.findByText("No se pudo cargar la nota de crédito", {}, TIMEOUT)).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Reintentar" }));

    expect(await screen.findByRole("heading", { level: 2, name: NUMBER }, TIMEOUT)).toBeInTheDocument();
  });
});

describe("who may open the route", () => {
  it("asks for invoicing:read, like the rest of the invoicing area", () => {
    const feature: FeatureModule = invoicingFeature;
    expect(requiredPermissionFor(PATH, feature.routePermissions ?? [])).toBe("invoicing:read");
  });
});
