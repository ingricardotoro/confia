import { screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { CaiAlertBadge, CaiStatusBadge } from "./CaiBadges.tsx";

// States. AW57, AW58: the two badges rendered with props alone. Loading, empty and error do not apply: a badge is drawn from a value that already
// arrived; success is each status and each level, always as text.
// The status and the alert level are always text, so no state is carried by colour alone (AA). The level is the server's: the badge only names it.
describe("CaiAlertBadge", () => {
  it.each([
    ["none", "Sin alerta"],
    ["informative", "Informativa"],
    ["warning", "Advertencia"],
    ["critical", "Crítica"],
  ] as const)("writes the level %s as %s", (level, text) => {
    renderWithAdminI18n(<CaiAlertBadge level={level} />);

    expect(screen.getByText(text)).toBeInTheDocument();
  });
});

describe("CaiStatusBadge", () => {
  it.each([
    ["pending", "Pendiente"],
    ["active", "Activo"],
    ["exhausted", "Agotado"],
    ["expired", "Vencido"],
    ["suspended", "Suspendido"],
  ] as const)("writes the status %s as %s", (status, text) => {
    renderWithAdminI18n(<CaiStatusBadge status={status} />);

    expect(screen.getByText(text)).toBeInTheDocument();
  });
});
