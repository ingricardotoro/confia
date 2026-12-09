import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import type { ReversalInForce } from "../payments-types.ts";
import { ReversalInForcePanel } from "./ReversalInForcePanel.tsx";

// States. AW57, AW58: the request in force of a payment rendered with props alone. It holds no data of its own, so loading, empty and error do not apply
// (the payment that carries it has them). Success: a pending request says its state, when it was asked and when it expires, and an approved one no longer
// speaks of an expiry; the way to open it is offered only when it is given.
const PENDING: ReversalInForce = { id: "r1", status: "PENDING", requestedAt: "2026-11-01T12:00:00Z", requestedBy: "a", expiresAt: "2026-11-04T12:00:00Z" };

describe("ReversalInForcePanel", () => {
  it("AW57: says the state, when it was asked and when it expires, and opens the request", async () => {
    const user = userEvent.setup();
    const onView = vi.fn();
    renderWithAdminI18n(<ReversalInForcePanel reversal={PENDING} onView={onView} />);

    expect(screen.getByRole("heading", { level: 3, name: "Solicitud de reverso" })).toBeInTheDocument();
    expect(screen.getByText("Pendiente de aprobación")).toBeInTheDocument();
    expect(screen.getByText("Solicitada")).toBeInTheDocument();
    expect(screen.getByText("Vence")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Ver la solicitud de reverso" }));

    expect(onView).toHaveBeenCalled();
  });

  it("AW57: an approved request says no expiry, and no way to open it is offered when none is given", () => {
    renderWithAdminI18n(<ReversalInForcePanel reversal={{ ...PENDING, status: "APPROVED" }} />);

    expect(screen.getByText("Aprobada")).toBeInTheDocument();
    expect(screen.queryByText("Vence")).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "Ver la solicitud de reverso" })).not.toBeInTheDocument();
  });
});
