import { useNavigate } from "@tanstack/react-router";
import { useAdminText } from "../../i18n/use-admin-text.ts";
import { moduleLanding, visibleModules, type ModuleDefinition } from "../../shared/navigation/module-navigation.ts";
import type { NavigationEntry } from "../../shared/navigation/navigation-entry.ts";
import { usePermissions } from "../../shared/permissions/permissions.tsx";
import { AppLauncher } from "./components/AppLauncher.tsx";

export interface LauncherContainerProps {
  /** The module map. A prop, so this file does not import the app's own registry. */
  readonly modules: readonly ModuleDefinition[];
  /** Every entry the features register. */
  readonly entries: readonly NavigationEntry[];
}

/**
 * The start page: it decides which modules the session can open (an entry visible per module, the same rule as the bar) and
 * where each one opens, and hands the result to the launcher. It reads no server data of its own: the permissions came with the
 * session, which the shell has already read.
 */
export function LauncherContainer({ modules, entries }: LauncherContainerProps) {
  const { t } = useAdminText();
  const navigate = useNavigate();
  const { can } = usePermissions();
  const launcherModules = visibleModules(modules, entries, can).map((module) => {
    const Icon = module.icon;
    return {
      id: module.id,
      label: t(module.labelKey),
      href: moduleLanding(module).to,
      icon: <Icon aria-hidden="true" strokeWidth={1.75} />,
      accent: module.accent,
    };
  });

  return (
    <AppLauncher
      title={t("home.title")}
      description={t("home.description")}
      navigationLabel={t("shell.modulesLabel")}
      modules={launcherModules}
      onNavigate={(href) => void navigate({ to: href })}
      empty={{ title: t("home.empty.title"), description: t("home.empty.description") }}
    />
  );
}
