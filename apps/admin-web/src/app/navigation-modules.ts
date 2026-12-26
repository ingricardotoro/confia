import { BadgePercent, ClipboardCheck, GraduationCap, ReceiptText, Settings2, Wallet } from "lucide-react";
import type { ModuleDefinition } from "../shared/navigation/module-navigation.ts";

/**
 * The modules of the app and what the bar of each lists (docs/cortes/admin-web-app-launcher.md section 2).
 * A feature declares its entries (route, label, permission); this map says where they sit, by entry `id`. The
 * order of the modules is the order of the launcher, and the order of the items is the order of the bar.
 * A menu left with one visible entry is drawn as a link, and a module with none is not offered.
 */
export const MODULES: readonly ModuleDefinition[] = [
  {
    id: "community",
    labelKey: "navigation.modules.community",
    icon: GraduationCap,
    accent: "sapphire",
    items: [
      { kind: "link", entryId: "students" },
      { kind: "link", entryId: "enrollments" },
      { kind: "link", entryId: "guardians" },
      { kind: "link", entryId: "imports" },
    ],
  },
  {
    id: "charges",
    labelKey: "navigation.modules.charges",
    icon: ReceiptText,
    accent: "amber",
    items: [
      { kind: "link", entryId: "charges" },
      { kind: "link", entryId: "charges-accrual" },
      {
        kind: "group",
        id: "charges-queries",
        labelKey: "navigation.menus.chargesQueries",
        entryIds: ["charges-statement", "charges-student-charges", "charges-integrity"],
      },
      {
        kind: "group",
        id: "charges-corrections",
        labelKey: "navigation.menus.chargesCorrections",
        entryIds: ["charges-manual", "charges-adjustments"],
      },
    ],
  },
  {
    id: "cash-payments",
    labelKey: "navigation.modules.cashPayments",
    icon: Wallet,
    accent: "teal",
    items: [
      { kind: "link", entryId: "payments-register" },
      { kind: "group", id: "cashbox", labelKey: "navigation.menus.cashbox", entryIds: ["cashbox", "cashbox-sessions"] },
      { kind: "group", id: "payments", labelKey: "navigation.menus.payments", entryIds: ["payments", "payments-reversals"] },
      { kind: "link", entryId: "invoicing-void-requests" },
    ],
  },
  {
    id: "scholarships",
    labelKey: "navigation.modules.scholarships",
    icon: BadgePercent,
    accent: "rose",
    items: [
      { kind: "group", id: "scholarships", labelKey: "navigation.menus.scholarships", entryIds: ["scholarships", "scholarships-awards"] },
      {
        kind: "group",
        id: "discounts",
        labelKey: "navigation.menus.discounts",
        entryIds: ["scholarships-discounts", "scholarships-discount-assignments"],
      },
      { kind: "link", entryId: "scholarships-simulator" },
    ],
  },
  {
    id: "settings",
    labelKey: "navigation.modules.settings",
    icon: Settings2,
    accent: "slate",
    items: [
      { kind: "link", entryId: "organization" },
      { kind: "link", entryId: "catalog" },
      { kind: "link", entryId: "ledger" },
      { kind: "link", entryId: "invoicing-cai-ranges" },
    ],
  },
  // The reports have no accent of their own: the launcher has five, one per earlier module, and a tile without one takes the primary.
  {
    id: "reports",
    labelKey: "navigation.modules.reports",
    icon: ClipboardCheck,
    items: [{ kind: "link", entryId: "reports-sequence-continuity" }],
  },
];
