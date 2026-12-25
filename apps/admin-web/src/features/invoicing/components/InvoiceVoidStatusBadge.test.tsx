import { screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { InvoiceVoidStatusBadge } from "./InvoiceVoidStatusBadge.tsx";

// States. AW57, AW58: the state of a void request rendered with props alone. Loading, error and empty do not apply: it draws a value it is given. Success: each of the four
// states is said in words (the text carries the meaning; the dot only adds to it).
describe("InvoiceVoidStatusBadge", () => {
  it.each([
    ["PENDING", "Pendiente de decisión"],
    ["APPROVED", "Aprobada"],
    ["REJECTED", "Rechazada"],
    ["EXPIRED", "Vencida"],
  ] as const)("AW57: says %s in words", (status, text) => {
    renderWithAdminI18n(<InvoiceVoidStatusBadge status={status} />);

    expect(screen.getByText(text)).toBeInTheDocument();
  });
});
