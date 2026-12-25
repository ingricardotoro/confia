import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { decidedVoidRequestBody, invoiceVoidRequestBody } from "../../../shared/test-support/invoice-responses.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { InvoiceVoidRequestDetailView, type InvoiceVoidRequestDetailViewProps } from "./InvoiceVoidRequestDetailView.tsx";

// States. AW57, AW58: one void request rendered with props alone. Loading: skeletons with a status for assistive technology. Error: the message with its retry. Blocked: a request that is
// not in reach (404) or a missing permission (403), as a warning. Empty does not apply: the request exists or the answer is blocked. Success: the data of the request, a note by state,
// and the decision actions only when they are given.
function props(override: Partial<InvoiceVoidRequestDetailViewProps> = {}): InvoiceVoidRequestDetailViewProps {
  return {
    state: { kind: "ready", request: invoiceVoidRequestBody(), isRequester: false, isIssuer: false },
    backHref: "/invoicing/void-requests",
    onBack: vi.fn(),
    onViewInvoice: vi.fn(),
    ...override,
  };
}

describe("InvoiceVoidRequestDetailView", () => {
  it("AW57: shows the skeleton with a status while it loads", () => {
    renderWithAdminI18n(<InvoiceVoidRequestDetailView {...props({ state: { kind: "loading" } })} />);

    expect(screen.getByRole("status")).toHaveTextContent("Cargando la solicitud de anulación.");
  });

  it("AW57: shows the error with its retry", async () => {
    const user = userEvent.setup();
    const onRetry = vi.fn();
    renderWithAdminI18n(<InvoiceVoidRequestDetailView {...props({ state: { kind: "error", title: "No se pudo cargar la solicitud de anulación", description: "Intente de nuevo.", onRetry } })} />);

    await user.click(screen.getByRole("button", { name: "Reintentar" }));

    expect(onRetry).toHaveBeenCalledTimes(1);
  });

  it("AW57: shows a blocked answer as a warning", () => {
    renderWithAdminI18n(<InvoiceVoidRequestDetailView {...props({ state: { kind: "blocked", title: "No encontramos esta solicitud", description: "No existe." } })} />);

    expect(screen.getByText("No encontramos esta solicitud")).toBeInTheDocument();
  });

  it("AW57: shows a pending request with its deadline, its data and the actions it is given", async () => {
    const user = userEvent.setup();
    const onApprove = vi.fn();
    const onReject = vi.fn();
    const onViewInvoice = vi.fn();
    const request = invoiceVoidRequestBody();
    renderWithAdminI18n(<InvoiceVoidRequestDetailView {...props({ onApprove, onReject, onViewInvoice })} />);

    expect(screen.getByRole("heading", { level: 2, name: "Anulación de la factura 001-002-01-00000007" })).toBeInTheDocument();
    expect(screen.getByText(/espera la decisión de otra persona y vence el/)).toBeInTheDocument();
    expect(screen.getByText(request.reasonText)).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Aprobar" }));
    await user.click(screen.getByRole("button", { name: "Rechazar" }));
    await user.click(screen.getByRole("button", { name: "Ver la factura" }));

    expect(onApprove).toHaveBeenCalledTimes(1);
    expect(onReject).toHaveBeenCalledTimes(1);
    expect(onViewInvoice).toHaveBeenCalledWith(request.invoiceId);
  });

  it("AW57: offers no decision when it is not given, and says that another person must decide to who asked or issued", () => {
    renderWithAdminI18n(<InvoiceVoidRequestDetailView {...props({ state: { kind: "ready", request: invoiceVoidRequestBody(), isRequester: true, isIssuer: false } })} />);

    expect(screen.queryByRole("button", { name: "Aprobar" })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Rechazar" })).not.toBeInTheDocument();
    expect(screen.getByText("Usted hizo esta solicitud, así que otra persona debe decidirla.")).toBeInTheDocument();
  });

  it.each([
    ["APPROVED", "Esta solicitud fue aprobada: la factura quedó anulada"],
    ["REJECTED", "Esta solicitud fue rechazada. La factura sigue emitida."],
  ] as const)("AW57: says what a %s request means", (outcome, note) => {
    renderWithAdminI18n(<InvoiceVoidRequestDetailView {...props({ state: { kind: "ready", request: decidedVoidRequestBody(outcome), isRequester: false, isIssuer: false } })} />);

    expect(screen.getByText(new RegExp(note))).toBeInTheDocument();
  });

  it("AW57: says that an expired request decided nothing", () => {
    renderWithAdminI18n(
      <InvoiceVoidRequestDetailView {...props({ state: { kind: "ready", request: invoiceVoidRequestBody({ status: "EXPIRED" }), isRequester: false, isIssuer: false } })} />,
    );

    expect(screen.getByText(/venció sin que nadie la decidiera/)).toBeInTheDocument();
  });

  it("AW57: shows the notice of what the person just did", () => {
    renderWithAdminI18n(<InvoiceVoidRequestDetailView {...props({ notice: { tone: "success", message: "La factura quedó anulada." } })} />);

    expect(screen.getByText("La factura quedó anulada.")).toBeInTheDocument();
  });
});
