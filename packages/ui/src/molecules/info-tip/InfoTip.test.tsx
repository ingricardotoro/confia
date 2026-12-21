import { screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it } from "vitest";
import { renderWithI18n } from "../../test/render";
import { InfoTip } from "./InfoTip";

const NOTE = "Tres dígitos que identifican el establecimiento en la autorización.";

function tip() {
  return (
    <>
      <InfoTip label="Código de establecimiento">{NOTE}</InfoTip>
      <button type="button">Afuera</button>
    </>
  );
}

const trigger = () => screen.getByRole("button", { name: "Más información sobre Código de establecimiento" });

describe("InfoTip", () => {
  it("shows an information button named from the catalog and the field label, closed", () => {
    renderWithI18n(tip());

    expect(trigger()).toHaveAttribute("aria-expanded", "false");
    expect(screen.queryByText(NOTE)).not.toBeInTheDocument();
  });

  it("opens on click and announces the note in a status region", async () => {
    const user = userEvent.setup();
    renderWithI18n(tip());

    await user.click(trigger());

    expect(await screen.findByRole("status")).toHaveTextContent(NOTE);
    expect(trigger()).toHaveAttribute("aria-expanded", "true");
  });

  // A click that took the focus would blur the field being filled; its validation on blur may then show an error above the button,
  // the form moves, and the release of the pointer lands outside the button, so the note never opens (found by the e2e gate, #429).
  it("opens on click without taking the focus from the field being filled", async () => {
    const user = userEvent.setup();
    renderWithI18n(
      <>
        <input aria-label="CAI" />
        {tip()}
      </>,
    );
    const field = screen.getByRole("textbox", { name: "CAI" });
    field.focus();

    await user.click(trigger());

    expect(await screen.findByRole("status")).toHaveTextContent(NOTE);
    expect(field).toHaveFocus();
  });

  it.each(["{Enter}", " "])("opens with the keyboard key %j and keeps the focus on the button", async (key) => {
    const user = userEvent.setup();
    renderWithI18n(tip());
    trigger().focus();

    await user.keyboard(key);

    expect(await screen.findByText(NOTE)).toBeVisible();
    expect(trigger()).toHaveFocus();
  });

  it("closes with Escape and keeps the focus on the button", async () => {
    const user = userEvent.setup();
    renderWithI18n(tip());
    trigger().focus();
    await user.keyboard("{Enter}");
    await screen.findByText(NOTE);

    await user.keyboard("{Escape}");

    await waitFor(() => {
      expect(screen.queryByText(NOTE)).not.toBeInTheDocument();
    });
    expect(trigger()).toHaveFocus();
  });

  it("closes on a second click on the button", async () => {
    const user = userEvent.setup();
    renderWithI18n(tip());
    await user.click(trigger());
    await screen.findByText(NOTE);

    await user.click(trigger());

    await waitFor(() => {
      expect(screen.queryByText(NOTE)).not.toBeInTheDocument();
    });
  });

  it("closes on a click outside", async () => {
    const user = userEvent.setup();
    renderWithI18n(tip());
    await user.click(trigger());
    await screen.findByText(NOTE);

    await user.click(screen.getByRole("button", { name: "Afuera" }));

    await waitFor(() => {
      expect(screen.queryByText(NOTE)).not.toBeInTheDocument();
    });
  });

  it("is not a dialog, so it does not look like a modal to the pages that look for dialogs", async () => {
    const user = userEvent.setup();
    renderWithI18n(tip());
    await user.click(trigger());
    await screen.findByText(NOTE);

    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
  });
});
