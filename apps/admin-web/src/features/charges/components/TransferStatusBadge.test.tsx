import { screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { TransferStatusBadge } from "./TransferStatusBadge.tsx";

// States. AW57, AW58: the badge of a transfer request rendered with props alone. It holds no data, so loading, empty and error do not apply.
// Success: each of the four states says itself in text; the dot is only a second carrier.
describe("TransferStatusBadge", () => {
  it.each([
    ["PENDING", "Pendiente de aprobación"],
    ["APPROVED", "Aprobada"],
    ["REJECTED", "Rechazada"],
    ["EXPIRED", "Vencida"],
  ] as const)("says %s in words", (status, text) => {
    renderWithAdminI18n(<TransferStatusBadge status={status} />);

    expect(screen.getByText(text)).toBeInTheDocument();
  });
});
