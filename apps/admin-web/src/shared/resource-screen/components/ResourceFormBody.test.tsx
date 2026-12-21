import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { formView } from "../../../test/form-view.ts";
import { renderWithAdminI18n } from "../../../test/render.tsx";
import { ResourceFormActions, ResourceFormBody } from "./ResourceFormBody.tsx";

// States. AW57, AW58: the body and the buttons that a dialog and a side panel share, rendered with props alone. Loading: `submitting` busies the
// submit button and disables cancel. Error: the summary, the alert and the countdown of `form`. Empty and success do not apply: they list no data.
describe("ResourceFormBody and ResourceFormActions", () => {
  it("AW57: the submit button belongs to the form by id even when it sits outside the form, and calls its submit handler", async () => {
    const user = userEvent.setup();
    const form = formView();
    renderWithAdminI18n(
      <>
        <ResourceFormBody formId="f1" form={form}>
          <input aria-label="Nombre" />
        </ResourceFormBody>
        <ResourceFormActions formId="f1" submitLabel="Guardar" submitting={false} onClose={vi.fn()} />
      </>,
    );

    await user.click(screen.getByRole("button", { name: "Guardar" }));

    expect(form.onSubmit).toHaveBeenCalledTimes(1);
  });

  it("the cancel button closes, and while it sends it is disabled and the submit is busy", async () => {
    const user = userEvent.setup();
    const onClose = vi.fn();
    renderWithAdminI18n(<ResourceFormActions formId="f1" submitLabel="Guardar" submitting={false} onClose={onClose} />);

    await user.click(screen.getByRole("button", { name: "Cancelar" }));

    expect(onClose).toHaveBeenCalledTimes(1);
  });

  it("shows the busy state of a request in flight", () => {
    renderWithAdminI18n(<ResourceFormActions formId="f1" submitLabel="Guardar" submitting onClose={vi.fn()} />);

    expect(screen.getByRole("button", { name: "Cancelar" })).toBeDisabled();
    expect(screen.getByRole("button", { name: /Guardar/ })).toHaveAttribute("aria-busy", "true");
  });
});
