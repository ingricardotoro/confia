import {
  Navigate,
  Outlet,
  useNavigate,
  useRouterState,
} from "@tanstack/react-router";
import type { NavigationMenuItem } from "@confia/ui";
import { SignedInPage } from "../../features/identity/signed-in/components/SignedInPage.tsx";
import { useSignedInSession } from "../../features/identity/signed-in/use-signed-in-session.ts";
import type { AccessSession } from "../../features/identity/session/index.ts";
import { useAdminText } from "../../i18n/use-admin-text.ts";
import { PermissionsProvider, usePermissions } from "../../shared/permissions/permissions.tsx";
import { requiredPermissionFor, type RoutePermission } from "../../shared/permissions/route-permissions.ts";
import {
  currentEntry,
  currentModule,
  visibleModules,
  type ModuleDefinition,
  type ResolvedBarItem,
} from "../../shared/navigation/module-navigation.ts";
import type { NavigationEntry } from "../../shared/navigation/navigation-entry.ts";
import { AppShell } from "./components/AppShell.tsx";
import { NoAccess } from "./components/NoAccess.tsx";

export interface AppShellContainerProps {
  readonly session: AccessSession;
  /** Where the person goes when the session is over, by any road. A prop, so this file does not import the routes. */
  readonly signInPath: string;
  readonly entries: readonly NavigationEntry[];
  /** The module map: which module and which menu of its bar lists each entry. A prop, so this file does not import the registry. */
  readonly modules: readonly ModuleDefinition[];
  /** The start page, the launcher, where the bar's Home and "Sin acceso" lead back to. */
  readonly homePath: string;
  /** The permission each part of the address needs. A part that is not listed is open to every signed in person. */
  readonly guards: readonly RoutePermission[];
}

interface ShellFrameProps {
  readonly entries: readonly NavigationEntry[];
  readonly modules: readonly ModuleDefinition[];
  readonly guards: readonly RoutePermission[];
  readonly homePath: string;
  readonly signingOut: boolean;
  readonly signOutFailed: boolean;
  readonly onSignOut: () => void;
}

// The router location is read here and not in the container: a change of location must not re-render the
// component that holds the session query, or leaving the shell would rebuild a query the sign out just
// emptied from the cache.
function ShellFrame({
  entries,
  modules: definitions,
  guards,
  homePath,
  signingOut,
  signOutFailed,
  onSignOut,
}: ShellFrameProps) {
  const { t } = useAdminText();
  const navigate = useNavigate();
  const { can } = usePermissions();
  const pathname = useRouterState({
    select: (state) => state.location.pathname,
  });
  // The bar lists only what the session can use (a menu with no entry left disappears, a module with none is not offered);
  // the server decides each request. The module of the page is the one that holds the entry with the longest matching path,
  // so a path below an entry, and a page the person cannot open, still show their module.
  const modules = visibleModules(definitions, entries, can);
  const current = currentEntry(entries, pathname);
  const module = currentModule(modules, current?.id);
  const required = requiredPermissionFor(pathname, guards);
  // A page of an entry that needs a second permission (a report that takes two) is shown only to a session that holds it too.
  const alsoRequired = current?.alsoRequired;
  const allowed = (required === undefined || can(required)) && (alsoRequired === undefined || can(alsoRequired));

  const toLink = (entry: NavigationEntry) => ({ id: entry.id, label: t(entry.labelKey), href: entry.to });
  const toItem = (item: ResolvedBarItem): NavigationMenuItem =>
    item.kind === "link"
      ? { kind: "link", ...toLink(item.entry) }
      : { kind: "group", id: item.id, label: t(item.labelKey), links: item.entries.map(toLink) };

  return (
    <AppShell
      homeHref={homePath}
      homeCurrent={pathname === homePath}
      contextLabel={module === undefined ? t("shell.brand") : t(module.labelKey)}
      items={module === undefined ? [] : module.items.map(toItem)}
      currentId={current?.id}
      onNavigate={(href) => void navigate({ to: href })}
      signingOut={signingOut}
      signOutFailed={signOutFailed}
      onSignOut={onSignOut}
    >
      {allowed ? (
        <Outlet />
      ) : (
        <NoAccess homeHref={homePath} onNavigate={() => void navigate({ to: homePath })} />
      )}
    </AppShell>
  );
}

/**
 * The layout route of every signed in page: it reads the session, shows the loading and the error of
 * that read as the full page the person already knew, and once the session is confirmed it draws the
 * shell around the outlet.
 */
export function AppShellContainer({
  session,
  signInPath,
  entries,
  modules,
  guards,
  homePath,
}: AppShellContainerProps) {
  const { t } = useAdminText();
  const signedIn = useSignedInSession(session);

  if (!signedIn.authenticated) return <Navigate to={signInPath} replace />;
  if (signedIn.read === "error")
    return (
      <SignedInPage
        status="error"
        message={t(signedIn.errorKey)}
        onRetry={signedIn.retry}
      />
    );
  if (signedIn.read === "loading") return <SignedInPage status="loading" />;

  return (
    <PermissionsProvider permissions={signedIn.permissions} accountId={signedIn.accountId}>
      <ShellFrame
        entries={entries}
        modules={modules}
        guards={guards}
        homePath={homePath}
        signingOut={signedIn.signingOut}
        signOutFailed={signedIn.signOutFailed}
        onSignOut={signedIn.signOut}
      />
    </PermissionsProvider>
  );
}
