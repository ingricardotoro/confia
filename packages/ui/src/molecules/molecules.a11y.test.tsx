import { afterEach, describe, expect, it } from "vitest";
import { createRoot, type Root } from "react-dom/client";
import type { ReactElement } from "react";
import "../tokens/index.css";
import { Input } from "../atoms/input";
import { I18nextProvider } from "react-i18next";
import { createUiI18n } from "../i18n/create-ui-i18n";
import { FormField } from "./form-field";
import { Sheet } from "./sheet";

// What a class string cannot prove in jsdom: the label of a disabled field is dimmed although it
// comes BEFORE the control (the order in which `peer-disabled` cannot reach it), and the error
// message takes the error color from the compiled stylesheet.
let root: Root | undefined;
let host: HTMLElement | undefined;

async function mount(ui: ReactElement): Promise<HTMLElement> {
  host = document.createElement("div");
  document.body.append(host);
  root = createRoot(host);
  root.render(ui);
  await new Promise((resolve) => requestAnimationFrame(() => requestAnimationFrame(resolve)));
  return host;
}

afterEach(() => {
  root?.unmount();
  host?.remove();
});

function reference(dom: HTMLElement, className: string): CSSStyleDeclaration {
  const element = document.createElement("div");
  element.className = className;
  dom.append(element);
  return getComputedStyle(element);
}

describe("FormField, with the real stylesheet", () => {
  it("dims the label of a disabled field that comes before its control, and only then", async () => {
    const dom = await mount(
      <>
        <FormField label="Activo" disabled>
          {(control) => <Input {...control} />}
        </FormField>
        <FormField label="Libre">{(control) => <Input {...control} />}</FormField>
      </>,
    );

    const [disabled, free] = [...dom.querySelectorAll("label")];
    expect(getComputedStyle(disabled as HTMLElement).opacity).toBe("0.7");
    expect(getComputedStyle(free as HTMLElement).opacity).toBe("1");
  });

  it("draws the error message in the error color and the invalid border on its control", async () => {
    const dom = await mount(
      <FormField label="Monto" error="Ingrese un monto">
        {(control) => <Input {...control} />}
      </FormField>,
    );
    const message = [...dom.querySelectorAll("p")].find((p) => p.textContent === "Ingrese un monto");
    const input = dom.querySelector("input");
    if (message === undefined || input === null) throw new Error("the field rendered no message or control");

    expect(getComputedStyle(message).color).toBe(reference(dom, "text-status-overdue-fg").color);
    expect(getComputedStyle(input).borderTopColor).toBe(reference(dom, "border border-(--input-invalid-border)").borderTopColor);
  });
});

describe("Sheet, with the real stylesheet", () => {
  it("fills the right edge at full height, above the overlay, and ends its entrance at rest", async () => {
    const dom = await mount(
      <I18nextProvider i18n={createUiI18n()}>
        <Sheet open onOpenChange={() => undefined} title="Nuevo rango" description="Registre los datos." container={document.body}>
          <p>Contenido</p>
        </Sheet>
      </I18nextProvider>,
    );
    // The entrance lasts --duration-slow (300ms); wait for it to end before measuring.
    await new Promise((resolve) => setTimeout(resolve, 450));
    const sheet = document.querySelector<HTMLElement>("[role='dialog']");
    const overlay = document.querySelector<HTMLElement>("[data-state='open'].fixed.inset-0");
    if (sheet === null || overlay === null) throw new Error("the sheet rendered no dialog or overlay");
    const box = sheet.getBoundingClientRect();

    expect(Math.round(box.right)).toBe(document.documentElement.clientWidth);
    expect(Math.round(box.height)).toBe(window.innerHeight);
    expect(Number(getComputedStyle(sheet).zIndex)).toBeGreaterThan(Number(getComputedStyle(overlay).zIndex));
    expect(getComputedStyle(sheet).transform).toMatch(/^(none|matrix\(1, 0, 0, 1, 0, 0\))$/);
    expect(dom).toBeDefined();
  });
});
