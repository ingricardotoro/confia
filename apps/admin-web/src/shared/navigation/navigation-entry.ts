import type { AnyRoute } from "@tanstack/react-router";
import type { AdminKey } from "../../i18n/resources.ts";
import type { Permission } from "../permissions/permission-codes.ts";
import type { RoutePermission } from "../permissions/route-permissions.ts";

/**
 * One entry of the navigation. A feature declares its own and the app registers it, so adding a
 * screen never means editing the shell. The label is a catalog key and not text: the shell resolves it.
 * Which module, and which menu of its bar, lists the entry is decided by the module map of the app
 * (app/navigation-modules.ts), by `id`.
 */
export interface NavigationEntry {
  readonly id: string;
  readonly labelKey: AdminKey;
  /** The path the entry leads to. It is current on this path and on any path below it. */
  readonly to: string;
  /** The permission the entry needs. The navigation lists the entry only when the session has it. */
  readonly permission?: Permission;
  /**
   * A second permission the entry needs together with `permission` (a report that the server only gives to a session holding both). The navigation lists the entry, and
   * the shell shows the page, only when the session has both. Display only: the server decides every request.
   */
  readonly alsoRequired?: Permission;
  /** The entry is current only on its own path, not on the paths below it. For an area whose address is a view of its own and whose other views sit below it. */
  readonly exact?: boolean;
}

/**
 * What a feature gives the app: its entry in the navigation and its routes. The routes are created
 * under the authenticated shell, so they are already behind the session guard.
 */
export interface FeatureModule {
  readonly navigation: NavigationEntry;
  /** Further entries of the same feature, when it has more than one view that earns its own place in the navigation. */
  readonly moreNavigation?: readonly NavigationEntry[];
  /**
   * The permission each part of the address needs (a prefix covers the pages below it). Without it the shell shows "Sin acceso"
   * in place of the page. A part that declares none is open to every signed in person.
   */
  readonly routePermissions?: readonly RoutePermission[];
  readonly createRoutes: (parent: AnyRoute) => AnyRoute[];
}

/** Whether `entry` is the page being shown: the exact path, or a path below it (the root matches only itself). */
export function isCurrentEntry(entry: Pick<NavigationEntry, "to" | "exact">, pathname: string): boolean {
  const current = pathname.replace(/\/+$/, "") || "/";
  if (entry.to === "/" || entry.exact === true) return current === entry.to;
  return current === entry.to || current.startsWith(`${entry.to}/`);
}
