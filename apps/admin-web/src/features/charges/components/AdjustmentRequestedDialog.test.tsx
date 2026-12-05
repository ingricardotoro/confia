import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { adjustmentRequest } from "../../../test/contract-responses.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { AdjustmentRequestedDialog } from "./AdjustmentRequestedDialog.tsx";

// States. AW57, AW58: the confirmation of a request rendered with props alone. It lists no data to load, so loading, empty and error do not apply.
// Success: the pending request with the amount exactly as the server answered it, and the way to open it.
describe("AdjustmentRequestedDialog", () => {
  it("AW57: shows the pending request with the amount the server answered, in lempiras, and says what is owed on the charge did not change", () => {
    renderWithAdminI18n(<AdjustmentRequestedDialog request={adjustmentRequest()} onView={vi.fn()} onClose={vi.fn()} />);

    const dialog = screen.getByRole("dialog", { name: "Solicitud enviada" });
    expect(within(dialog).getByText(/Lo que se debe del cargo todavía no cambió/)).toBeInTheDocument();
    expect(within(dialog).getByText("Mensualidad")).toBeInTheDocument();
    expect(within(dialog).getByText("2027-02")).toBeInTheDocument();
    expect(within(dialog).getByText("100.00 lempiras hondureños")).toBeInTheDocument();
    expect(within(dialog).getByText("Pendiente de aprobación")).toBeInTheDocument();
  });

  it("AW57: names a charge with no concept with a dash", () => {
    renderWithAdminI18n(<AdjustmentRequestedDialog request={adjustmentRequest({ conceptName: null, conceptCode: null })} onView={vi.fn()} onClose={vi.fn()} />);

    expect(within(screen.getByRole("dialog")).getByText("—")).toBeInTheDocument();
  });

  it("AW57: opens the request or closes, each reporting its click", async () => {
    const user = userEvent.setup();
    const onView = vi.fn();
    const onClose = vi.fn();
    renderWithAdminI18n(<AdjustmentRequestedDialog request={adjustmentRequest()} onView={onView} onClose={onClose} />);

    await user.click(screen.getByRole("button", { name: "Ver la solicitud" }));
    await user.click(screen.getByRole("button", { name: "Listo" }));

    expect(onView).toHaveBeenCalled();
    expect(onClose).toHaveBeenCalled();
  });
});
