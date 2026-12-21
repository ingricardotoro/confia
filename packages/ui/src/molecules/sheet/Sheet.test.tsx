import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { useRef, useState } from "react";
import { describe, expect, it, vi } from "vitest";
import { Button } from "../../atoms/button";
import { Input } from "../../atoms/input";
import { renderWithI18n } from "../../test/render";
import { FormField } from "../form-field";
import { Sheet, type SheetProps } from "./Sheet";

function Harness({ onOpenChange, ...props }: Partial<SheetProps> & { onOpenChange?: (open: boolean) => void }) {
  const [open, setOpen] = useState(false);
  return (
    <>
      <Button
        onClick={() => {
          setOpen(true);
        }}
      >
        Abrir
      </Button>
      <Sheet
        open={open}
        onOpenChange={(next) => {
          setOpen(next);
          onOpenChange?.(next);
        }}
        title="Nuevo rango"
        description="Registre los datos de la autorización."
        footer={<Button>Guardar</Button>}
        {...props}
      >
        <FormField label="Nombre">{(control) => <Input {...control} />}</FormField>
      </Sheet>
    </>
  );
}

describe("Sheet", () => {
  it("is not in the page while closed", () => {
    renderWithI18n(<Harness />);

    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });

  it("opens as a dialog named by its title and described by its description, focusing the first field", async () => {
    const user = userEvent.setup();
    renderWithI18n(<Harness />);

    await user.click(screen.getByRole("button", { name: "Abrir" }));

    const sheet = await screen.findByRole("dialog", { name: "Nuevo rango" });
    expect(sheet).toHaveAccessibleDescription("Registre los datos de la autorización.");
    await waitFor(() => {
      expect(screen.getByRole("textbox", { name: "Nombre" })).toHaveFocus();
    });
  });

  it("anchors to the right edge, full height, and does not center like a dialog", async () => {
    const user = userEvent.setup();
    renderWithI18n(<Harness />);
    await user.click(screen.getByRole("button", { name: "Abrir" }));

    const sheet = await screen.findByRole("dialog");

    expect(sheet).toHaveClass("right-0", "inset-y-0");
    expect(sheet).not.toHaveClass("left-1/2");
  });

  it.each([
    ["md", "max-w-[28rem]"],
    ["lg", "max-w-[40rem]"],
  ] as const)("size %s sets its width", async (size, width) => {
    const user = userEvent.setup();
    renderWithI18n(<Harness size={size} />);
    await user.click(screen.getByRole("button", { name: "Abrir" }));

    expect(await screen.findByRole("dialog")).toHaveClass(width);
  });

  it("keeps the footer actions in the dialog and reachable by keyboard", async () => {
    const user = userEvent.setup();
    renderWithI18n(<Harness />);
    await user.click(screen.getByRole("button", { name: "Abrir" }));
    const sheet = await screen.findByRole("dialog");

    expect(within(sheet).getByRole("button", { name: "Guardar" })).toBeVisible();
    await user.tab();
    expect(within(sheet).getByRole("button", { name: "Guardar" })).toHaveFocus();
  });

  it("closes with Escape and returns the focus to the control that opened it", async () => {
    const user = userEvent.setup();
    const onOpenChange = vi.fn();
    renderWithI18n(<Harness onOpenChange={onOpenChange} />);
    const opener = screen.getByRole("button", { name: "Abrir" });
    await user.click(opener);
    await screen.findByRole("dialog");

    await user.keyboard("{Escape}");

    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    });
    expect(onOpenChange).toHaveBeenLastCalledWith(false);
    expect(opener).toHaveFocus();
  });

  it("closes with its close button, named from the catalog", async () => {
    const user = userEvent.setup();
    renderWithI18n(<Harness />);
    await user.click(screen.getByRole("button", { name: "Abrir" }));

    await user.click(await screen.findByRole("button", { name: "Cerrar" }));

    await waitFor(() => {
      expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    });
  });

  it("renders without a footer", async () => {
    const user = userEvent.setup();
    renderWithI18n(<Harness footer={undefined} />);
    await user.click(screen.getByRole("button", { name: "Abrir" }));

    const sheet = await screen.findByRole("dialog");

    expect(within(sheet).queryByRole("button", { name: "Guardar" })).not.toBeInTheDocument();
  });

  it("makes the body the scroll area, so the header and the footer stay in view", async () => {
    const user = userEvent.setup();
    renderWithI18n(<Harness />);
    await user.click(screen.getByRole("button", { name: "Abrir" }));
    const sheet = await screen.findByRole("dialog");

    expect(screen.getByRole("textbox").closest(".overflow-y-auto")).not.toBeNull();
    expect(sheet).toHaveClass("flex-col");
  });

  it("puts the initial focus on the control it is told to, instead of the first field", async () => {
    const user = userEvent.setup();
    function WithInitialFocus() {
      const ref = useRef<HTMLButtonElement>(null);
      return <Harness initialFocusRef={ref} footer={<Button ref={ref}>Guardar</Button>} />;
    }
    renderWithI18n(<WithInitialFocus />);

    await user.click(screen.getByRole("button", { name: "Abrir" }));

    await waitFor(() => {
      expect(screen.getByRole("button", { name: "Guardar" })).toHaveFocus();
    });
  });
});
