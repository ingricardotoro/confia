import { screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { ManualChargeStatusBadge } from "./ManualChargeStatusBadge.tsx";

// States. AW57, AW58: the badge of a manual charge request rendered with props alone. It holds no data, so loading, empty and error do not apply.
// Success: each of the four states says itself in text, with a dot that is a second carrier and is hidden from assistive technology.
describe("ManualChargeStatusBadge", () => {
  it.each([
    ["PENDING", "Pendiente de aprobación", "filled"],
    ["APPROVED", "Aprobada", "filled"],
    ["REJECTED", "Rechazada", "hollow"],
    ["EXPIRED", "Vencida", "hollow"],
  ] as const)("AW57: says %s in text, with a %s dot", (status, text, dot) => {
    renderWithAdminI18n(<ManualChargeStatusBadge status={status} />);

    const badge = screen.getByText(text);
    expect(badge.firstElementChild).toHaveAttribute("data-dot", dot);
    expect(badge.firstElementChild).toHaveAttribute("aria-hidden", "true");
  });
});
