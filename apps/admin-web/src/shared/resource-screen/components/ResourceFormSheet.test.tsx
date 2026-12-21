import { screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { formView } from "../../../test/form-view.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import type { ResourceFormView } from "./ResourceFormBody.tsx";
import { ResourceFormSheet } from "./ResourceFormSheet.tsx";

// States. AW57, AW58: the side panel of a form rendered with props alone: no Query provider, no router, no request.
// Loading: `submitting` (the button is busy, the wait is told in the polite region and the panel does not
// close). Error: `summary` after a failed submit, `alert` for a failure the fields do not explain, and
// `countdown` after a 429. Empty and success do not apply: it lists no data, and a saved form closes.
function renderSheet(form: ResourceFormView, onClose = vi.fn()) {
  renderWithAdminI18n(
    <ResourceFormSheet title="Registrar un rango" description="Anote los datos de la autorización." submitLabel="Registrar" form={form} onClose={onClose}>
      <label>
        Nombre
        <input />
      </label>
    </ResourceFormSheet>,
  );
  return onClose;
}

describe("ResourceFormSheet", () => {
  it("AW57: is a named and described panel anchored to the right, with the fields, a cancel and a submit button", async () => {
    const user = userEvent.setup();
    const form = formView();
    const onClose = renderSheet(form);

    const sheet = screen.getByRole("dialog", { name: "Registrar un rango" });
    expect(sheet).toHaveAccessibleDescription("Anote los datos de la autorización.");
    expect(sheet).toHaveClass("right-0", "inset-y-0");
    expect(within(sheet).getByLabelText("Nombre")).toBeInTheDocument();
    await user.click(within(sheet).getByRole("button", { name: "Registrar" }));
    expect(form.onSubmit).toHaveBeenCalledTimes(1);
    await user.click(within(sheet).getByRole("button", { name: "Cancelar" }));

    expect(onClose).toHaveBeenCalledTimes(1);
  });

  it("closes with Escape and with its close button", async () => {
    const user = userEvent.setup();
    const onClose = renderSheet(formView());

    await user.keyboard("{Escape}");
    await user.click(screen.getByRole("button", { name: "Cerrar" }));

    expect(onClose).toHaveBeenCalledTimes(2);
  });

  it("puts the focus on the first field when it opens", async () => {
    renderSheet(formView());

    expect(await screen.findByLabelText("Nombre")).toHaveFocus();
  });

  it("the error state shows the summary with a link to each field, and the alert with the trace id", () => {
    renderSheet(
      formView({
        summary: [{ controlId: "missing", message: "Este dato es obligatorio." }],
        alert: { message: "No tiene permiso para realizar esta acción.", traceId: "trace-1" },
      }),
    );

    expect(screen.getByText("Hay 1 campo con error.")).toBeInTheDocument();
    expect(screen.getByRole("alert")).toHaveTextContent("No tiene permiso para realizar esta acción.");
    expect(screen.getByRole("alert")).toHaveTextContent("Identificador para soporte: trace-1");
  });

  it("shows the wait after a 429 outside every live region", () => {
    renderSheet(formView({ countdown: { remaining: "Puede intentar de nuevo en 30 s." } }));

    expect(screen.getByText("Puede intentar de nuevo en 30 s.").closest("[aria-live]")).toBeNull();
  });

  it("the loading state marks the submit button busy, tells the wait politely, and does not close", async () => {
    const user = userEvent.setup();
    const form = formView({ submitting: true, liveMessage: "Guardando los datos." });
    const onClose = renderSheet(form);

    const submit = screen.getByRole("button", { name: /Registrar/ });
    expect(submit).toHaveAttribute("aria-busy", "true");
    expect(screen.getByText("Guardando los datos.")).toHaveAttribute("aria-live", "polite");
    expect(screen.getByRole("button", { name: "Cancelar" })).toBeDisabled();
    await user.keyboard("{Escape}");
    await user.click(submit);

    expect(onClose).not.toHaveBeenCalled();
    expect(form.onSubmit).not.toHaveBeenCalled();
  });
});
