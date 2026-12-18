import { describe, expect, it } from "vitest";
import { readFixture, realTokenSources, resolveToken, themeDeclarations, type Theme } from "./__fixtures__/css";

// WCAG 2.1 contrast over the pairs of docs/ui-ux/01 section 5, computed from the stylesheets
// themselves (docs/ui-ux/03 section 2: automatic over the tokens). 4.5:1 for text, 3:1 for the
// components of the interface.
const TEXT = 4.5;
const COMPONENT = 3;

interface Pair {
  foreground: string;
  background: string;
  minimum: number;
}

const STATES = ["paid", "pending", "partial", "overdue", "void", "promised", "refunded"] as const;
const SURFACE = "--color-bg-surface";
const SOFT = { foreground: "--color-primary-soft-fg", background: "--color-primary-soft-bg", minimum: TEXT };

// Not enforced, each with its citation. Listed here so the exemption has one home.
const EXEMPT = [
  { token: "--color-text-disabled", reason: "WCAG 1.4.3 exempts inactive components; docs/ui-ux/01 section 5.1" },
  { token: "--color-border-subtle", reason: "decorative divider, WCAG 1.4.11 does not apply; docs/ui-ux/01 section 5.2" },
];

// Every foreground and background token pair declared in semantic.css that a theme can render. The
// text and link tokens are measured on the three surfaces; the brand soft pair and the feedback
// colours (icons, borders) on the base surface.
const sharedPairs: Pair[] = [
  ...["--color-bg-surface", "--color-bg-canvas", "--color-bg-surface-elevated"].flatMap((background) => [
    { foreground: "--color-text-primary", background, minimum: TEXT },
    { foreground: "--color-text-secondary", background, minimum: TEXT },
    { foreground: "--color-text-tertiary", background, minimum: TEXT },
    { foreground: "--color-text-link", background, minimum: TEXT },
  ]),
  // Dense-data surfaces (docs/ui-ux/07 section 3.3). Tertiary text on bg-subtle is not asserted: it is
  // forbidden there in the light theme (4.34:1) and only valid as an icon.
  ...["--color-text-primary", "--color-text-secondary"].map((foreground) => ({
    foreground,
    background: "--color-bg-subtle",
    minimum: TEXT,
  })),
  ...["--color-text-primary", "--color-text-secondary", "--color-text-tertiary", "--color-text-link"].map((foreground) => ({
    foreground,
    background: "--color-bg-hover",
    minimum: TEXT,
  })),
  { foreground: "--color-feedback-success-fg", background: "--color-feedback-success-bg", minimum: TEXT },
  // The navy sidebar (docs/ui-ux/07 section 3.4 and 3.6).
  { foreground: "--color-sidebar-fg", background: "--color-sidebar-bg", minimum: TEXT },
  { foreground: "--color-sidebar-fg-muted", background: "--color-sidebar-bg", minimum: TEXT },
  { foreground: "--color-sidebar-active-fg", background: "--color-sidebar-bg", minimum: TEXT },
  { foreground: "--color-sidebar-active-fg", background: "--color-sidebar-active-bg", minimum: TEXT },
  { foreground: "--color-sidebar-fg", background: "--color-sidebar-hover-bg", minimum: TEXT },
  { foreground: "--color-sidebar-indicator", background: "--color-sidebar-bg", minimum: COMPONENT },
  { foreground: "--color-sidebar-indicator", background: "--color-sidebar-active-bg", minimum: COMPONENT },
  { foreground: "--color-sidebar-focus", background: "--color-sidebar-bg", minimum: COMPONENT },
  { foreground: "--color-sidebar-focus", background: "--color-sidebar-active-bg", minimum: COMPONENT },
  // The module bar and the launcher tile (design note docs/cortes/admin-web-app-launcher.md section 8.4).
  { foreground: "--color-module-bar-fg", background: "--color-module-bar-bg", minimum: TEXT },
  { foreground: "--color-module-bar-fg", background: "--color-module-bar-hover-bg", minimum: TEXT },
  { foreground: "--color-module-bar-active-fg", background: "--color-module-bar-bg", minimum: TEXT },
  { foreground: "--color-module-bar-active-fg", background: "--color-module-bar-active-bg", minimum: TEXT },
  { foreground: "--color-module-bar-active-fg", background: "--color-module-bar-hover-bg", minimum: TEXT },
  { foreground: "--color-module-bar-indicator", background: "--color-module-bar-bg", minimum: COMPONENT },
  { foreground: "--color-module-bar-indicator", background: "--color-module-bar-active-bg", minimum: COMPONENT },
  { foreground: "--color-module-bar-focus", background: "--color-module-bar-bg", minimum: COMPONENT },
  { foreground: "--color-module-bar-focus", background: "--color-module-bar-hover-bg", minimum: COMPONENT },
  { foreground: "--color-module-bar-focus", background: "--color-module-bar-active-bg", minimum: COMPONENT },
  { foreground: "--color-launcher-icon-fg", background: "--color-launcher-icon-bg", minimum: TEXT },
  // The bar tokens the inverse Button and the panel read: the link and focus ring on the surfaces.
  { foreground: "--color-primary-fg", background: "--color-launcher-icon-bg", minimum: TEXT },
  ...[1, 2, 3, 4, 5, 6].map((index) => ({ foreground: `--color-chart-${String(index)}`, background: SURFACE, minimum: COMPONENT })),
  { foreground: "--color-border-interactive", background: SURFACE, minimum: COMPONENT },
  { foreground: "--color-border-focus", background: SURFACE, minimum: COMPONENT },
  SOFT,
  ...["success", "warning", "danger", "info"].map((kind) => ({
    foreground: `--color-feedback-${kind}`,
    background: SURFACE,
    minimum: COMPONENT,
  })),
  ...["--color-primary", "--color-primary-hover", "--color-primary-active"].map((background) => ({
    foreground: "--color-primary-fg",
    background,
    minimum: TEXT,
  })),
  ...STATES.flatMap((state) => [
    { foreground: `--color-status-${state}-fg`, background: `--color-status-${state}-bg`, minimum: TEXT },
    { foreground: `--color-status-${state}-border`, background: SURFACE, minimum: COMPONENT },
    { foreground: "--color-primary-fg", background: `--color-status-${state}-solid-bg`, minimum: TEXT },
  ]),
];

const lightPairs: Pair[] = sharedPairs;
const darkPairs: Pair[] = sharedPairs;

function luminance(hex: string): number {
  const channels = [1, 3, 5].map((start) => parseInt(hex.slice(start, start + 2), 16) / 255);
  const [red = 0, green = 0, blue = 0] = channels.map((value) =>
    value <= 0.03928 ? value / 12.92 : ((value + 0.055) / 1.055) ** 2.4,
  );
  return 0.2126 * red + 0.7152 * green + 0.0722 * blue;
}

function ratio(foreground: string, background: string): number {
  const [lighter = 0, darker = 0] = [luminance(foreground), luminance(background)].sort((a, b) => b - a);
  return (lighter + 0.05) / (darker + 0.05);
}

function failingPairs(pairs: Pair[], declarations: Map<string, string>): string[] {
  return pairs.flatMap(({ foreground, background, minimum }) => {
    const measured = ratio(resolveToken(foreground, declarations), resolveToken(background, declarations));
    return measured < minimum
      ? [`${foreground} on ${background}: ${measured.toFixed(2)}:1, needs ${String(minimum)}:1`]
      : [];
  });
}

describe("the contrast of the token pairs", () => {
  it("meets 4.5:1 for text and 3:1 for components in the light theme", () => {
    const declarations = themeDeclarations(realTokenSources(), "light");

    expect(lightPairs.length).toBeGreaterThan(0);
    expect(failingPairs(lightPairs, declarations)).toEqual([]);
  });

  it.each<Theme>(["dark", "dark-media"])("meets the same minimums in the dark theme, %s block", (theme) => {
    const declarations = themeDeclarations(realTokenSources(), theme);

    expect(darkPairs.length).toBeGreaterThan(0);
    expect(failingPairs(darkPairs, declarations)).toEqual([]);
  });

  it("reproduces the ratios published in docs/ui-ux/01 section 5", () => {
    const light = themeDeclarations(realTokenSources(), "light");
    const measure = (foreground: string, background: string) =>
      ratio(resolveToken(foreground, light), resolveToken(background, light)).toFixed(2);

    expect(measure("--color-text-primary", SURFACE)).toBe("17.85");
    expect(measure("--color-text-secondary", SURFACE)).toBe("7.58");
    expect(measure("--color-text-tertiary", SURFACE)).toBe("4.76");
  });

  it("names the pair that falls short [fixture]", () => {
    const declarations = themeDeclarations([readFixture("low-contrast.css")], "light");

    expect(
      failingPairs([{ foreground: "--color-text-secondary", background: SURFACE, minimum: TEXT }], declarations),
    ).toEqual(["--color-text-secondary on --color-bg-surface: 2.56:1, needs 4.5:1"]);
  });

  it("publishes the module bar ratios of the design note section 8.4 in both themes", () => {
    const measure = (theme: Theme, foreground: string, background: string) => {
      const declarations = themeDeclarations(realTokenSources(), theme);
      return ratio(resolveToken(foreground, declarations), resolveToken(background, declarations)).toFixed(2);
    };

    expect(measure("light", "--color-module-bar-fg", "--color-module-bar-bg")).toBe("6.31");
    expect(measure("light", "--color-module-bar-fg", "--color-module-bar-hover-bg")).toBe("7.01");
    expect(measure("light", "--color-module-bar-active-fg", "--color-module-bar-active-bg")).toBe("8.15");
    expect(measure("light", "--color-launcher-icon-fg", "--color-launcher-icon-bg")).toBe("7.33");
    expect(measure("dark", "--color-module-bar-fg", "--color-module-bar-bg")).toBe("13.05");
    expect(measure("dark", "--color-module-bar-fg", "--color-module-bar-hover-bg")).toBe("11.07");
    expect(measure("dark", "--color-module-bar-active-fg", "--color-module-bar-active-bg")).toBe("14.53");
    expect(measure("dark", "--color-module-bar-indicator", "--color-module-bar-bg")).toBe("7.66");
    expect(measure("dark-media", "--color-module-bar-focus", "--color-module-bar-bg")).toBe("7.66");
  });

  it("measures the dark aliases that follow the new primary on the dark surface", () => {
    const dark = themeDeclarations(realTokenSources(), "dark");
    const measure = (foreground: string, background: string) =>
      ratio(resolveToken(foreground, dark), resolveToken(background, dark)).toFixed(2);

    expect(measure("--color-text-link", SURFACE)).toBe("8.37");
    expect(measure("--color-border-focus", SURFACE)).toBe("5.52");
    expect(measure("--color-primary-soft-fg", "--color-primary-soft-bg")).toBe("6.84");
  });

  it("exempts only the disabled text and the decorative border, each with its citation", () => {
    const enforced = new Set([...lightPairs, ...darkPairs].map((pair) => pair.foreground));

    for (const { token, reason } of EXEMPT) {
      expect(enforced.has(token), token).toBe(false);
      expect(reason).toMatch(/docs\/ui-ux\/01 section 5\.[12]/);
    }
  });
});
