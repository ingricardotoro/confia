import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { caiRange } from "../../../test/contract-responses.ts";
import { formView } from "../../../test/form-view.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { ActivateCaiRangeDialog, SuspendCaiRangeDialog } from "./CaiRangeDecisionDialogs.tsx";

// States. AW57, AW58: the two decision dialogs of a CAI range rendered with props alone. Loading: `form.submitting`, drawn by the dialog. Error: the
// `alert` of the form and the `reasonError` of the suspension. Empty does not apply: a dialog lists no data. Success: each dialog restating the range.
const RANGE = caiRange({ cai: "AAAA11-BBBB22", documentType: "invoice", establishmentCode: "001", emissionPointCode: "002", rangeFrom: 1, rangeTo: 1000, issuanceDeadline: "2027-07-01" });

describe("ActivateCaiRangeDialog", () => {
  it("restates the range and says that whoever registered it cannot activate it", () => {
    renderWithAdminI18n(<ActivateCaiRangeDialog range={RANGE} form={formView()} onClose={vi.fn()} />);

    const dialog = screen.getByRole("dialog", { name: "Activar el rango CAI" });
    expect(within(dialog).getByText("AAAA11-BBBB22")).toBeInTheDocument();
    expect(within(dialog).getByText("Factura")).toBeInTheDocument();
    expect(within(dialog).getByText("1 a 1,000")).toBeInTheDocument();
    expect(within(dialog).getByText(/Quien registró el rango no puede activarlo/)).toBeInTheDocument();
  });

  it("shows the refusal of the server in the alert, and closes on cancel", async () => {
    const onClose = vi.fn();
    renderWithAdminI18n(<ActivateCaiRangeDialog range={RANGE} form={formView({ alert: { message: "Ya hay otro rango activo.", traceId: "trace-1" } })} onClose={onClose} />);

    expect(screen.getByRole("alert")).toHaveTextContent("Ya hay otro rango activo.");
    await userEvent.click(screen.getByRole("button", { name: "Cancelar" }));
    expect(onClose).toHaveBeenCalledTimes(1);
  });

  it("while it sends, the confirm button waits", () => {
    renderWithAdminI18n(<ActivateCaiRangeDialog range={RANGE} form={formView({ submitting: true, liveMessage: "Activando el rango." })} onClose={vi.fn()} />);

    expect(screen.getByRole("button", { name: /Activar rango$/ })).toHaveAttribute("aria-busy", "true");
    expect(screen.getByText("Activando el rango.")).toBeInTheDocument();
  });
});

describe("SuspendCaiRangeDialog", () => {
  const suspendProps = { range: RANGE, reason: "", form: formView(), onReasonChange: vi.fn(), onReasonBlur: vi.fn(), onClose: vi.fn() };

  it("restates the range, says that it cannot be reactivated nor its numbers registered again, and asks for a required reason of up to 500 characters", () => {
    renderWithAdminI18n(<SuspendCaiRangeDialog {...suspendProps} />);

    const dialog = screen.getByRole("dialog", { name: "Suspender el rango CAI" });
    expect(within(dialog).getByText("AAAA11-BBBB22")).toBeInTheDocument();
    expect(within(dialog).getByText(/no se puede reactivar/)).toBeInTheDocument();
    // The numbers of a suspended range still count for the overlap: registering them again is refused.
    expect(within(dialog).getByText(/sus números no se pueden volver a registrar/)).toBeInTheDocument();
    expect(within(dialog).queryByText(/registrarlo de nuevo/)).not.toBeInTheDocument();
    const reason = within(dialog).getByLabelText(/^Motivo de la suspensión/);
    expect(reason).toBeRequired();
    expect(reason).toHaveAttribute("maxlength", "500");
    expect(reason).toHaveAccessibleDescription(/hasta 500 caracteres/);
  });

  it("reports the reason as it is typed and on blur", async () => {
    const user = userEvent.setup();
    const handlers = { onReasonChange: vi.fn(), onReasonBlur: vi.fn() };
    renderWithAdminI18n(<SuspendCaiRangeDialog {...suspendProps} {...handlers} />);

    await user.type(screen.getByLabelText(/^Motivo de la suspensión/), "E");
    await user.tab();

    expect(handlers.onReasonChange).toHaveBeenCalledWith("E");
    expect(handlers.onReasonBlur).toHaveBeenCalled();
  });

  it("shows the error of the reason under it", () => {
    renderWithAdminI18n(<SuspendCaiRangeDialog {...suspendProps} reasonError="Este dato es obligatorio." />);

    expect(screen.getByLabelText(/^Motivo de la suspensión/)).toBeInvalid();
    expect(screen.getByLabelText(/^Motivo de la suspensión/)).toHaveAccessibleDescription(/Este dato es obligatorio/);
  });
});
