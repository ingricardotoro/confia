import { describe, expect, it } from "vitest";
import { currentEntry, currentModule, moduleLanding, visibleModules } from "../shared/navigation/module-navigation.ts";
import type { Permission } from "../shared/permissions/permission-codes.ts";
import { FEATURES } from "./features.ts";
import { MODULES } from "./navigation-modules.ts";

// The module map against the entries the features really register (docs/cortes/admin-web-app-launcher.md section 2).
const ENTRIES = FEATURES.flatMap((feature) => [feature.navigation, ...(feature.moreNavigation ?? [])]);
const canOnly =
  (...granted: Permission[]) =>
  (permission: Permission) =>
    granted.includes(permission);

function barOf(moduleId: string, can: (permission: Permission) => boolean): string[] {
  const module = visibleModules(MODULES, ENTRIES, can).find((candidate) => candidate.id === moduleId);
  return (module?.items ?? []).map((item) => (item.kind === "link" ? item.entry.id : `${item.id}[${item.entries.map((entry) => entry.id).join(",")}]`));
}

describe("the module map", () => {
  it("holds the six modules of the design, in order, the reports last", () => {
    expect(MODULES.map((module) => module.id)).toEqual(["community", "charges", "cash-payments", "scholarships", "settings", "reports"]);
  });

  it("gives each of the five first modules its own accent color (owner decision of 2026-12-15), and the reports the primary of the launcher, which has no sixth accent", () => {
    expect(MODULES.map((module) => [module.id, module.accent])).toEqual([
      ["community", "sapphire"],
      ["charges", "amber"],
      ["cash-payments", "teal"],
      ["scholarships", "rose"],
      ["settings", "slate"],
      ["reports", undefined],
    ]);
  });

  it("places every registered entry in exactly one module", () => {
    const placed = MODULES.flatMap((module) => module.items.flatMap((slot) => (slot.kind === "link" ? [slot.entryId] : slot.entryIds)));

    expect([...placed].sort()).toEqual(ENTRIES.map((entry) => entry.id).sort());
    expect(new Set(placed).size).toBe(placed.length);
  });

  it("names no entry that does not exist", () => {
    const known = new Set(ENTRIES.map((entry) => entry.id));
    const named = MODULES.flatMap((module) => module.items.flatMap((slot) => (slot.kind === "link" ? [slot.entryId] : slot.entryIds)));

    expect(named.filter((id) => !known.has(id))).toEqual([]);
  });

  it("gives every menu a distinct id", () => {
    const ids = MODULES.flatMap((module) => module.items.flatMap((slot) => (slot.kind === "group" ? [slot.id] : [])));

    expect(new Set(ids).size).toBe(ids.length);
  });
});

describe("the module map over permissions", () => {
  it("shows a cashier the module of cash and payments, opening on Cobrar", () => {
    const can = canOnly("payments:create", "cashbox:create", "payments:read");
    const modules = visibleModules(MODULES, ENTRIES, can);

    expect(modules.map((module) => module.id)).toEqual(["cash-payments"]);
    expect(modules[0] && moduleLanding(modules[0]).id).toBe("payments-register");
    expect(barOf("cash-payments", can)).toEqual(["payments-register", "cashbox", "payments[payments,payments-reversals]"]);
  });

  it("opens a supervisor without payments:create on their cashbox sessions", () => {
    const can = canOnly("cashbox:read", "payments:read");
    const [module] = visibleModules(MODULES, ENTRIES, can);

    expect(module && moduleLanding(module).id).toBe("cashbox-sessions");
    // The group of cashbox keeps one entry, so it is a direct link.
    expect(barOf("cash-payments", can)).toEqual(["cashbox-sessions", "payments[payments,payments-reversals]"]);
  });

  it("lists every module and every menu to a session that holds all the permissions", () => {
    const can = () => true;

    expect(visibleModules(MODULES, ENTRIES, can).map((module) => module.id)).toEqual(MODULES.map((module) => module.id));
    expect(barOf("charges", can)).toEqual([
      "charges",
      "charges-accrual",
      "charges-queries[charges-statement,charges-student-charges,charges-integrity]",
      "charges-corrections[charges-manual,charges-adjustments]",
    ]);
    expect(barOf("community", can)).toEqual(["students", "enrollments", "guardians", "imports"]);
    expect(barOf("settings", can)).toEqual(["organization", "catalog", "ledger", "invoicing-cai-ranges"]);
  });

  it("shows the module of the scholarships with its simulator, which only needs charges:read", () => {
    const can = canOnly("charges:read");

    expect(visibleModules(MODULES, ENTRIES, can).map((module) => module.id)).toEqual(["charges", "scholarships"]);
    expect(barOf("scholarships", can)).toEqual(["scholarships-simulator"]);
  });

  it("lists Rangos CAI under the settings module to a session that holds invoicing:read, and to nobody else", () => {
    const reader = canOnly("invoicing:read");

    // The same permission opens the inbox of void requests, in the module of cash and payments.
    expect(visibleModules(MODULES, ENTRIES, reader).map((module) => module.id)).toEqual(["cash-payments", "settings"]);
    expect(barOf("settings", reader)).toEqual(["invoicing-cai-ranges"]);
    // Registering or approving ranges does not show the entry without reading them: the entry follows the read permission.
    expect(barOf("settings", canOnly("invoicing:configure", "invoicing:approve"))).toEqual([]);
    expect(barOf("settings", canOnly("catalog:read"))).toEqual(["catalog"]);
  });

  it("lists Anulaciones de factura in the module of cash and payments to a session that holds invoicing:read, after the menus it already had, and to nobody else", () => {
    expect(barOf("cash-payments", canOnly("invoicing:read"))).toEqual(["invoicing-void-requests"]);
    expect(barOf("cash-payments", () => true)).toEqual(["payments-register", "cashbox[cashbox,cashbox-sessions]", "payments[payments,payments-reversals]", "invoicing-void-requests"]);
    // Asking or deciding does not show the entry without reading: the entry follows the read permission.
    expect(barOf("cash-payments", canOnly("invoicing:request-void", "invoicing:void"))).toEqual([]);
  });

  it("lists Continuidad de correlativos in the module of the reports only to a session that holds reporting:read and invoicing:export together", () => {
    expect(barOf("reports", canOnly("reporting:read", "invoicing:export"))).toEqual(["reports-sequence-continuity"]);
    expect(visibleModules(MODULES, ENTRIES, canOnly("reporting:read", "invoicing:export")).map((module) => module.id)).toEqual(["reports"]);
    // Each permission alone is not enough: the cashier reads invoices but does not export them, and a reader of reports cannot see fiscal correlatives without the export.
    expect(barOf("reports", canOnly("reporting:read"))).toEqual([]);
    expect(barOf("reports", canOnly("invoicing:export"))).toEqual([]);
    expect(barOf("reports", canOnly("reporting:read", "invoicing:read"))).toEqual([]);
    expect(visibleModules(MODULES, ENTRIES, canOnly("reporting:read")).map((module) => module.id)).toEqual([]);
  });

  it("shows no module to a session with no permission", () => {
    expect(visibleModules(MODULES, ENTRIES, canOnly())).toEqual([]);
  });

  it("finds the module of a deep path, and none for the start page or an unknown path", () => {
    const modules = visibleModules(MODULES, ENTRIES, () => true);
    const at = (path: string) => currentModule(modules, currentEntry(ENTRIES, path)?.id)?.id;

    expect(at("/cashbox/sessions/abc")).toBe("cash-payments");
    expect(at("/imports")).toBe("community");
    expect(at("/ledger/accounts")).toBe("settings");
    expect(at("/invoicing/cai-ranges/abc")).toBe("settings");
    expect(at("/invoicing/void-requests/abc")).toBe("cash-payments");
    expect(at("/reports/sequence-continuity")).toBe("reports");
    expect(at("/reports/sequence-continuity/abc")).toBe("reports");
    expect(at("/")).toBeUndefined();
    expect(at("/unknown")).toBeUndefined();
  });
});
