import { Settings2, Wallet } from "lucide-react";
import { describe, expect, it } from "vitest";
import type { Permission } from "../permissions/permission-codes.ts";
import { currentEntry, currentModule, moduleLanding, visibleModules, type ModuleDefinition } from "./module-navigation.ts";
import type { NavigationEntry } from "./navigation-entry.ts";

// The pure rules of the module launcher and the module bar (docs/cortes/admin-web-app-launcher.md section 2.6).
const ENTRIES: readonly NavigationEntry[] = [
  { id: "register", labelKey: "navigation.paymentsRegister", to: "/payments/register", permission: "payments:create" },
  { id: "cashbox", labelKey: "navigation.cashbox", to: "/cashbox", exact: true, permission: "cashbox:create" },
  { id: "sessions", labelKey: "navigation.cashSessions", to: "/cashbox/sessions", permission: "cashbox:read" },
  { id: "payments", labelKey: "navigation.payments", to: "/payments", exact: true, permission: "payments:read" },
  { id: "reversals", labelKey: "navigation.paymentsReversals", to: "/payments/reversals", permission: "payments:read" },
  { id: "organization", labelKey: "navigation.organization", to: "/organization", permission: "organization:read" },
  { id: "open", labelKey: "navigation.catalog", to: "/open" },
];

const MODULES: readonly ModuleDefinition[] = [
  {
    id: "cash",
    labelKey: "navigation.modules.cashPayments",
    icon: Wallet,
    items: [
      { kind: "link", entryId: "register" },
      { kind: "group", id: "cashbox", labelKey: "navigation.menus.cashbox", entryIds: ["cashbox", "sessions"] },
      { kind: "group", id: "payments", labelKey: "navigation.menus.payments", entryIds: ["payments", "reversals"] },
    ],
  },
  {
    id: "settings",
    labelKey: "navigation.modules.settings",
    icon: Settings2,
    items: [
      { kind: "link", entryId: "organization" },
      { kind: "link", entryId: "open" },
    ],
  },
];

const canOnly =
  (...granted: Permission[]) =>
  (permission: Permission) =>
    granted.includes(permission);

describe("visibleModules", () => {
  it("lists a module with every item its permissions allow, in the order of the map", () => {
    const [cash] = visibleModules(MODULES, ENTRIES, canOnly("payments:create", "cashbox:create", "cashbox:read", "payments:read"));

    expect(cash?.items.map((item) => (item.kind === "link" ? item.entry.id : `${item.id}:${item.entries.map((entry) => entry.id).join("+")}`))).toEqual([
      "register",
      "cashbox:cashbox+sessions",
      "payments:payments+reversals",
    ]);
  });

  it("lists an entry with a second permission only when the session holds both, and an entry with one permission as before", () => {
    const entries: readonly NavigationEntry[] = [
      { id: "report", labelKey: "navigation.reportsSequenceContinuity", to: "/reports/x", permission: "reporting:read", alsoRequired: "invoicing:export" },
      { id: "organization", labelKey: "navigation.organization", to: "/organization", permission: "organization:read" },
    ];
    const modules: readonly ModuleDefinition[] = [
      { id: "reports", labelKey: "navigation.modules.reports", icon: Settings2, items: [{ kind: "link", entryId: "report" }] },
      { id: "settings", labelKey: "navigation.modules.settings", icon: Settings2, items: [{ kind: "link", entryId: "organization" }] },
    ];
    const visible = (...granted: Permission[]) => visibleModules(modules, entries, canOnly(...granted)).map((module) => module.id);

    expect(visible("reporting:read", "invoicing:export")).toEqual(["reports"]);
    expect(visible("reporting:read")).toEqual([]);
    expect(visible("invoicing:export")).toEqual([]);
    expect(visible("organization:read")).toEqual(["settings"]);
    expect(visible("reporting:read", "invoicing:export", "organization:read")).toEqual(["reports", "settings"]);
  });

  it("hides a module that has no visible entry", () => {
    const modules = visibleModules(MODULES, ENTRIES, canOnly("organization:read"));

    expect(modules.map((module) => module.id)).toEqual(["settings"]);
  });

  it("hides every module from a session with no permission, except for an entry that needs none", () => {
    expect(visibleModules(MODULES, ENTRIES, canOnly()).map((module) => module.id)).toEqual(["settings"]);
    expect(visibleModules(MODULES, [], canOnly())).toEqual([]);
  });

  it("draws a group left with one visible entry as a direct link with the label of that entry", () => {
    const [cash] = visibleModules(MODULES, ENTRIES, canOnly("cashbox:read", "payments:read"));

    expect(cash?.items).toEqual([
      { kind: "link", entry: ENTRIES[2] },
      { kind: "group", id: "payments", labelKey: "navigation.menus.payments", entries: [ENTRIES[3], ENTRIES[4]] },
    ]);
  });

  it("drops a group none of whose entries is visible", () => {
    const [cash] = visibleModules(MODULES, ENTRIES, canOnly("payments:create"));

    expect(cash?.items).toEqual([{ kind: "link", entry: ENTRIES[0] }]);
  });

  it("ignores an id of the map that no entry registers", () => {
    const stale: readonly ModuleDefinition[] = MODULES.slice(1).map((module) => ({ ...module, items: [{ kind: "link", entryId: "gone" }, { kind: "link", entryId: "open" }] }));

    expect(visibleModules(stale, ENTRIES, canOnly())[0]?.items).toEqual([{ kind: "link", entry: ENTRIES[6] }]);
  });
});

describe("moduleLanding", () => {
  it("is the first visible entry of the module, in the order of the map", () => {
    const [cash] = visibleModules(MODULES, ENTRIES, canOnly("payments:create", "cashbox:read"));
    expect(cash && moduleLanding(cash).id).toBe("register");
  });

  it("falls to the next entry when the first is not visible (a supervisor without payments:create)", () => {
    const [cash] = visibleModules(MODULES, ENTRIES, canOnly("cashbox:read", "payments:read"));
    expect(cash && moduleLanding(cash).id).toBe("sessions");
  });

  it("looks inside the groups", () => {
    const [cash] = visibleModules(MODULES, ENTRIES, canOnly("payments:read"));
    expect(cash && moduleLanding(cash).id).toBe("payments");
  });
});

describe("currentEntry and currentModule", () => {
  it("takes the entry with the longest matching path", () => {
    expect(currentEntry(ENTRIES, "/cashbox/sessions/abc")?.id).toBe("sessions");
    expect(currentEntry(ENTRIES, "/payments/reversals")?.id).toBe("reversals");
  });

  it("respects an exact entry: a view below it belongs to the entry that owns that path", () => {
    expect(currentEntry(ENTRIES, "/payments")?.id).toBe("payments");
    expect(currentEntry(ENTRIES, "/payments/register")?.id).toBe("register");
    expect(currentEntry(ENTRIES, "/cashbox/sessions")?.id).toBe("sessions");
  });

  it("gives a view below an exact entry that no other entry owns (a detail) to that exact entry, so its module stays", () => {
    expect(currentEntry(ENTRIES, "/payments/some-id")?.id).toBe("payments");
    expect(currentEntry(ENTRIES, "/cashbox/some-session-view")?.id).toBe("cashbox");
    expect(currentModule(visibleModules(MODULES, ENTRIES, canOnly("payments:read")), currentEntry(ENTRIES, "/payments/some-id")?.id)?.id)
      .toBe("cash");
    expect(currentEntry(ENTRIES, "/paymentsx")).toBeUndefined();
  });

  it("has no current entry on the start page or an unknown path", () => {
    expect(currentEntry(ENTRIES, "/")).toBeUndefined();
    expect(currentEntry(ENTRIES, "/nowhere")).toBeUndefined();
  });

  it("is the visible module that holds the current entry, even when that entry is not visible to the session", () => {
    const modules = visibleModules(MODULES, ENTRIES, canOnly("cashbox:read"));

    expect(currentModule(modules, "sessions")?.id).toBe("cash");
    expect(currentModule(modules, "register")?.id).toBe("cash");
    // The settings module stays visible through its entry that needs no permission.
    expect(currentModule(modules, "organization")?.id).toBe("settings");
    expect(currentModule(visibleModules(MODULES.slice(0, 1), ENTRIES, canOnly("cashbox:read")), "organization")).toBeUndefined();
    expect(currentModule(modules, undefined)).toBeUndefined();
  });
});
