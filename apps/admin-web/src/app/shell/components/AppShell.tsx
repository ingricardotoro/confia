import { Alert, Button, type NavigationMenuItem } from "@confia/ui";
import type { ReactNode } from "react";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { ModuleBar } from "./ModuleBar.tsx";

export interface AppShellProps {
  /** The address of the launcher, where the way back from a module leads. */
  readonly homeHref: string;
  /** Whether the launcher is the page being shown. */
  readonly homeCurrent: boolean;
  /** Already translated. The name of the current module, or the product name when the page belongs to none. */
  readonly contextLabel: string;
  /** The elements of the current module's bar. Empty when there is no current module. */
  readonly items: readonly NavigationMenuItem[];
  /** The id of the link of the page being shown. */
  readonly currentId?: string | undefined;
  readonly onNavigate: (href: string) => void;
  readonly signingOut: boolean;
  readonly signOutFailed: boolean;
  readonly onSignOut: () => void;
  /** The page: the outlet of the router. */
  readonly children: ReactNode;
}

/**
 * The frame of every signed in page: a skip link, the module bar with the account area and the sign out, and the `main`
 * region. While signing out the button is busy and stays enabled, so the focus is not lost; the container ignores the
 * clicks that come meanwhile. A failed sign out says so in a strip under the bar. It shows nothing about the person: the
 * session read keeps its metadata in the query cache and out of the screen.
 */
export function AppShell({
  homeHref,
  homeCurrent,
  contextLabel,
  items,
  currentId,
  onNavigate,
  signingOut,
  signOutFailed,
  onSignOut,
  children,
}: AppShellProps) {
  const { t } = useAdminText();

  return (
    <div className="flex min-h-dvh flex-col bg-bg-canvas text-text-primary">
      <a
        href="#contenido"
        className="print:hidden sr-only focus:not-sr-only focus:absolute focus:top-2 focus:left-2 focus:z-50 focus:rounded-md focus:bg-bg-surface focus:px-3 focus:py-2 focus:text-text-link focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-border-focus"
      >
        {t("shell.skipToContent")}
      </a>
      <ModuleBar
        homeLabel={t("navigation.home")}
        homeHref={homeHref}
        homeCurrent={homeCurrent}
        contextLabel={contextLabel}
        navigationLabel={t("shell.navigationLabel")}
        accountLabel={t("shell.accountLabel")}
        items={items}
        currentId={currentId}
        onNavigate={onNavigate}
        compactMenuLabels={{ open: t("shell.moduleMenu"), close: t("shell.closeModuleMenu") }}
        account={
          <Button variant="inverse" size="sm" loading={signingOut} onClick={onSignOut}>
            {signOutFailed ? t("signedIn.retrySignOut") : t("signedIn.signOut")}
          </Button>
        }
      />
      {signOutFailed ? (
        <div className="print:hidden shrink-0 px-6 pt-4">
          <Alert variant="destructive">{t("signedIn.signOutFailed")}</Alert>
        </div>
      ) : null}
      <main id="contenido" tabIndex={-1} className="min-w-0 flex-1 px-6 py-6 xl:px-8 print:p-0">
        {children}
      </main>
    </div>
  );
}
