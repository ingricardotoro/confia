import type { IconTileProps } from "@confia/ui";
import type { LucideIcon } from "lucide-react";
import type { AdminKey } from "../../i18n/resources.ts";
import type { Permission } from "../permissions/permission-codes.ts";
import { isCurrentEntry, type NavigationEntry } from "./navigation-entry.ts";

/**
 * The module map (docs/cortes/admin-web-app-launcher.md section 2): which modules the launcher offers and what
 * each module bar lists, by entry `id`. These are the pure rules over it; the map itself lives in the app.
 */

/** One element of a module bar: a link to an entry, or a menu that opens a list of entries. */
export type ModuleBarSlot =
  | { readonly kind: "link"; readonly entryId: string }
  | { readonly kind: "group"; readonly id: string; readonly labelKey: AdminKey; readonly entryIds: readonly string[] };

export interface ModuleDefinition {
  readonly id: string;
  readonly labelKey: AdminKey;
  readonly icon: LucideIcon;
  /** The color of its launcher tile; the label, never the hue, names the module. Omitted, the tile takes the primary. */
  readonly accent?: IconTileProps["accent"];
  /** The elements of the module bar, in order. */
  readonly items: readonly ModuleBarSlot[];
}

/** An element of a module bar once the permissions of the session were applied. */
export type ResolvedBarItem =
  | { readonly kind: "link"; readonly entry: NavigationEntry }
  | { readonly kind: "group"; readonly id: string; readonly labelKey: AdminKey; readonly entries: readonly NavigationEntry[] };

export interface ResolvedModule {
  readonly id: string;
  readonly labelKey: AdminKey;
  readonly icon: LucideIcon;
  readonly accent?: IconTileProps["accent"];
  /** What the session can use, in order. A group with one visible entry is already a link; a group with none is gone. */
  readonly items: readonly ResolvedBarItem[];
  /** Every entry id the module holds, visible or not: the current page belongs to its module even when its link is hidden. */
  readonly memberIds: ReadonlySet<string>;
}

function entryIdsOf(slot: ModuleBarSlot): readonly string[] {
  return slot.kind === "link" ? [slot.entryId] : slot.entryIds;
}

/** The modules the session can open: those that keep at least one visible entry. Hiding is a courtesy; the server decides each request. */
export function visibleModules(
  definitions: readonly ModuleDefinition[],
  entries: readonly NavigationEntry[],
  can: (permission: Permission) => boolean,
): readonly ResolvedModule[] {
  const byId = new Map(entries.map((entry) => [entry.id, entry] as const));
  const visible = (id: string): NavigationEntry | undefined => {
    const entry = byId.get(id);
    return entry !== undefined && (entry.permission === undefined || can(entry.permission)) && (entry.alsoRequired === undefined || can(entry.alsoRequired)) ? entry : undefined;
  };

  return definitions.flatMap((definition) => {
    const items = definition.items.flatMap((slot): ResolvedBarItem[] => {
      if (slot.kind === "link") {
        const entry = visible(slot.entryId);
        return entry === undefined ? [] : [{ kind: "link", entry }];
      }
      const held = slot.entryIds.flatMap((id) => visible(id) ?? []);
      if (held.length === 0) return [];
      const [only] = held;
      if (held.length === 1 && only !== undefined) return [{ kind: "link", entry: only }];
      return [{ kind: "group", id: slot.id, labelKey: slot.labelKey, entries: held }];
    });
    if (items.length === 0) return [];
    const memberIds = new Set(definition.items.flatMap(entryIdsOf));
    return [{ id: definition.id, labelKey: definition.labelKey, icon: definition.icon, accent: definition.accent, items, memberIds }];
  });
}

/** The entry a module opens: its first visible one, in the order of the map. */
export function moduleLanding(module: ResolvedModule): NavigationEntry {
  const [first] = module.items;
  if (first === undefined) throw new Error(`The module ${module.id} has no visible entry.`);
  return first.kind === "link" ? first.entry : (first.entries[0] as NavigationEntry);
}

/**
 * The entry of the page being shown: the one whose path matches the longest. A view below an exact entry that no other entry owns (the
 * detail of a payment below "/payments") belongs to that exact entry, so the module bar keeps its module. None on the start page or an
 * unknown path.
 */
export function currentEntry(entries: readonly NavigationEntry[], pathname: string): NavigationEntry | undefined {
  const longest = (matches: (entry: NavigationEntry) => boolean) =>
    entries
      .filter(matches)
      .reduce<NavigationEntry | undefined>((best, entry) => (best === undefined || entry.to.length > best.to.length ? entry : best), undefined);
  return longest((entry) => isCurrentEntry(entry, pathname)) ?? longest((entry) => pathname.startsWith(`${entry.to}/`));
}

/** The visible module that holds the entry `entryId`, if any. */
export function currentModule(modules: readonly ResolvedModule[], entryId: string | undefined): ResolvedModule | undefined {
  return entryId === undefined ? undefined : modules.find((module) => module.memberIds.has(entryId));
}
