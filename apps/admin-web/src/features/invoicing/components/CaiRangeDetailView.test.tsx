import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { caiRange } from "../../../test/contract-responses.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { CaiRangeDetailView, type CaiRangeDetailViewProps } from "./CaiRangeDetailView.tsx";

// States. AW57, AW58: the detail of a CAI range rendered with props alone: loading (the shape of the page), error (a message with a retry), and ready
// (the data, with the actions only when the container passes them). The range is fictitious.
function props(override: Partial<CaiRangeDetailViewProps> = {}): CaiRangeDetailViewProps {
  return {
    state: { kind: "ready", range: caiRange({ cai: "AAAA11-BBBB22", status: "pending" }) },
    backHref: "/invoicing/cai-ranges",
    onBack: vi.fn(),
    ...override,
  };
}

describe("CaiRangeDetailView", () => {
  it("shows a skeleton with the shape of the page while the range loads", () => {
    renderWithAdminI18n(<CaiRangeDetailView {...props({ state: { kind: "loading" } })} />);

    expect(screen.getByRole("region", { name: "Rangos CAI" })).toHaveAttribute("aria-busy", "true");
    expect(screen.queryByRole("button")).not.toBeInTheDocument();
  });

  it("shows the error with a retry that asks again", async () => {
    const onRetry = vi.fn();
    renderWithAdminI18n(<CaiRangeDetailView {...props({ state: { kind: "error", title: "No se pudo cargar el rango CAI", description: "Detalle", onRetry } })} />);

    await userEvent.click(screen.getByRole("button", { name: "Reintentar" }));

    expect(screen.getByText("No se pudo cargar el rango CAI")).toBeInTheDocument();
    expect(onRetry).toHaveBeenCalledTimes(1);
  });

  it("draws no action when the container passes none", () => {
    renderWithAdminI18n(<CaiRangeDetailView {...props()} />);

    expect(screen.getByRole("heading", { level: 2, name: "AAAA11-BBBB22" })).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Activar/ })).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /Suspender/ })).not.toBeInTheDocument();
  });

  it("draws each action the container passes, named after the range, and calls it", async () => {
    const onActivate = vi.fn();
    const onSuspend = vi.fn();
    renderWithAdminI18n(<CaiRangeDetailView {...props({ onActivate, onSuspend })} />);

    await userEvent.click(screen.getByRole("button", { name: "Activar el rango AAAA11-BBBB22" }));
    await userEvent.click(screen.getByRole("button", { name: "Suspender el rango AAAA11-BBBB22" }));

    expect(onActivate).toHaveBeenCalledTimes(1);
    expect(onSuspend).toHaveBeenCalledTimes(1);
  });

  it("shows the result of the last action in a live region", () => {
    renderWithAdminI18n(<CaiRangeDetailView {...props({ notice: { tone: "success", message: "Se activó el rango «AAAA11-BBBB22»." } })} />);

    expect(screen.getByText("Se activó el rango «AAAA11-BBBB22».").closest("[aria-live]")).toHaveAttribute("aria-live", "polite");
  });
});
