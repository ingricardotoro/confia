import { screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { RefundStatusBadge } from "./RefundStatusBadge.tsx";

// States. AW57, AW58: the badge of a refund rendered with props alone. It holds no data, so loading, empty and error do not apply.
// Success: each of the six states says itself in text; the dot is only a second carrier.
describe("RefundStatusBadge", () => {
  it.each([
    ["PENDING", "Pendiente de aprobación"],
    ["APPROVED", "Aprobado, falta entregar"],
    ["REJECTED", "Rechazado"],
    ["EXPIRED", "Vencido"],
    ["CANCELLED", "Cancelado"],
    ["DELIVERED", "Entregado"],
  ] as const)("says %s in words", (status, text) => {
    renderWithAdminI18n(<RefundStatusBadge status={status} />);

    expect(screen.getByText(text)).toBeInTheDocument();
  });
});
