import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { CaiRangeRegistrationView } from "./CaiRangeRegistrationView.tsx";

// States. AW57, AW58: the frame of the registration screen of a CAI range, rendered with props alone. Loading, empty and error do not apply: the screen
// lists no data and loads none, and the failures of a send belong to the form it frames. Success: the heading of the view, what the registration means, the way
// back to the list, and the form it is given.
function view(onBack = vi.fn()) {
  return renderWithAdminI18n(
    <CaiRangeRegistrationView backHref="/invoicing/cai-ranges?status=active" onBack={onBack}>
      <p>El formulario</p>
    </CaiRangeRegistrationView>,
  );
}

describe("CaiRangeRegistrationView", () => {
  it("has the level 2 heading of the view, with what the registration means, and no level 1 (that one is the area's)", () => {
    view();

    expect(screen.getByRole("heading", { level: 2, name: "Registrar un rango CAI" })).toBeInTheDocument();
    expect(screen.getByText(/El rango queda pendiente hasta que lo active un Super Administrador distinto de usted/)).toBeInTheDocument();
    expect(screen.queryByRole("heading", { level: 1 })).not.toBeInTheDocument();
    expect(screen.getByText("El formulario")).toBeInTheDocument();
  });

  it("offers the way back with the address of the list, which a plain click hands to the router and a modified one keeps for the browser", async () => {
    const user = userEvent.setup();
    const onBack = vi.fn();
    view(onBack);

    const back = screen.getByRole("link", { name: "Volver a los rangos CAI" });
    expect(back).toHaveAttribute("href", "/invoicing/cai-ranges?status=active");
    await user.click(back);
    expect(onBack).toHaveBeenCalledTimes(1);

    await user.keyboard("{Control>}");
    await user.click(back);
    await user.keyboard("{/Control}");
    expect(onBack).toHaveBeenCalledTimes(1);
  });
});
