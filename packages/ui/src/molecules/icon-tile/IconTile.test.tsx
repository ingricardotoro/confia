import { screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import { renderWithI18n } from "../../test/render";
import { IconTile } from "./IconTile";

describe("IconTile", () => {
  it("is one link named by its label, whose icon is decorative", () => {
    renderWithI18n(<IconTile label="Caja y pagos" href="/payments/register" icon={<span>icono</span>} />);

    const link = screen.getByRole("link", { name: "Caja y pagos" });
    expect(link).toHaveAttribute("href", "/payments/register");
    expect(screen.getByText("icono").parentElement).toHaveAttribute("aria-hidden", "true");
    expect(screen.getAllByRole("link")).toHaveLength(1);
  });

  it("draws the icon box and the label with the launcher tokens, never a literal color", () => {
    renderWithI18n(<IconTile label="Cargos" href="/charges" icon={<span>icono</span>} />);

    const box = screen.getByText("icono").parentElement;
    expect(box?.className).toContain("bg-launcher-icon-bg");
    expect(box?.className).toContain("text-launcher-icon-fg");
    expect(box?.className).not.toMatch(/#[0-9a-f]{3,8}|\b(?:bg|text)-(?:blue|slate|white|black|indigo|violet)\b/i);
  });

  it("keeps a touch target of at least 104 by 112 px and the label to two lines", () => {
    renderWithI18n(<IconTile label="Becas y descuentos" href="/scholarships" icon={<span>icono</span>} />);

    const link = screen.getByRole("link", { name: "Becas y descuentos" });
    expect(link).toHaveClass("min-w-26", "min-h-28");
    expect(screen.getByText("Becas y descuentos")).toHaveClass("line-clamp-2");
  });

  it("offers a default size of 64 px and a compact one", () => {
    renderWithI18n(
      <>
        <IconTile label="Normal" href="/a" icon={<span>normal</span>} />
        <IconTile label="Compacta" href="/b" icon={<span>compacta</span>} size="sm" />
      </>,
    );

    expect(screen.getByText("normal").parentElement).toHaveClass("size-16");
    expect(screen.getByText("compacta").parentElement).toHaveClass("size-12");
  });

  it("offers a large size of 80 px for the launcher, with a wider touch target", () => {
    renderWithI18n(<IconTile label="Grande" href="/a" icon={<span>grande</span>} size="lg" />);

    expect(screen.getByText("grande").parentElement).toHaveClass("size-20");
    expect(screen.getByRole("link", { name: "Grande" })).toHaveClass("min-w-30", "min-h-32");
  });

  it("paints the icon box with the accent token of the module, the label still naming it", () => {
    renderWithI18n(
      <>
        <IconTile label="Caja y pagos" href="/a" icon={<span>caja</span>} accent="teal" />
        <IconTile label="Configuración" href="/b" icon={<span>ajustes</span>} accent="slate" />
        <IconTile label="Sin acento" href="/c" icon={<span>base</span>} />
      </>,
    );

    expect(screen.getByText("caja").parentElement).toHaveClass("bg-launcher-accent-teal", "text-launcher-icon-fg");
    expect(screen.getByText("ajustes").parentElement).toHaveClass("bg-launcher-accent-slate");
    expect(screen.getByText("base").parentElement).toHaveClass("bg-launcher-icon-bg");
    expect(screen.getByRole("link", { name: "Caja y pagos" })).toBeInTheDocument();
  });

  it("shows the keyboard focus ring and is reached with Tab", async () => {
    const user = userEvent.setup();
    renderWithI18n(<IconTile label="Cargos" href="/charges" icon={<span>icono</span>} />);

    await user.tab();

    const link = screen.getByRole("link", { name: "Cargos" });
    expect(link).toHaveFocus();
    expect(link).toHaveClass("focus-visible:outline-2", "focus-visible:outline-border-focus");
  });

  it("lets the application draw the link, for client side navigation", async () => {
    const user = userEvent.setup();
    const onNavigate = vi.fn();
    renderWithI18n(
      <IconTile
        label="Cargos"
        href="/charges"
        icon={<span>icono</span>}
        renderLink={({ href, className, children }) => (
          <a
            href={href}
            className={className}
            data-router="yes"
            onClick={(event) => {
              event.preventDefault();
              onNavigate(href);
            }}
          >
            {children}
          </a>
        )}
      />,
    );

    await user.click(screen.getByRole("link", { name: "Cargos" }));

    expect(screen.getByRole("link", { name: "Cargos" })).toHaveAttribute("data-router", "yes");
    expect(onNavigate).toHaveBeenCalledWith("/charges");
  });
});
