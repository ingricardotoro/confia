import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { manualChargeRequest } from "../../../test/contract-responses.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { ManualChargeRequestedDialog } from "./ManualChargeRequestedDialog.tsx";

// States. AW57, AW58: the confirmation of a request rendered with props alone. It lists no data to load, so loading, empty and error do not apply.
// Success: the pending request with the base, the tax and the total exactly as the server computed them, and the way to open it.
describe("ManualChargeRequestedDialog", () => {
  it("AW57: shows the pending request with the amounts the server computed, in lempiras, and says the account did not change", () => {
    renderWithAdminI18n(<ManualChargeRequestedDialog request={manualChargeRequest()} onView={vi.fn()} onClose={vi.fn()} />);

    const dialog = screen.getByRole("dialog", { name: "Solicitud enviada" });
    expect(within(dialog).getByText(/La cuenta del estudiante todavía no cambió/)).toBeInTheDocument();
    expect(within(dialog).getByText("Reposición de carné")).toBeInTheDocument();
    expect(within(dialog).getByText("500.00 lempiras hondureños")).toBeInTheDocument();
    expect(within(dialog).getByText("75.00 lempiras hondureños")).toBeInTheDocument();
    expect(within(dialog).getByText("575.00 lempiras hondureños")).toBeInTheDocument();
    expect(within(dialog).getByText("Pendiente de aprobación")).toBeInTheDocument();
  });

  it("AW57: opens the request or closes, each reporting its click", async () => {
    const user = userEvent.setup();
    const onView = vi.fn();
    const onClose = vi.fn();
    renderWithAdminI18n(<ManualChargeRequestedDialog request={manualChargeRequest()} onView={onView} onClose={onClose} />);

    await user.click(screen.getByRole("button", { name: "Ver la solicitud" }));
    await user.click(screen.getByRole("button", { name: "Listo" }));

    expect(onView).toHaveBeenCalled();
    expect(onClose).toHaveBeenCalled();
  });
});
