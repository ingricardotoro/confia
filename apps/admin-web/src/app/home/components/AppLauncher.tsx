import { IconTile, type IconTileProps } from "@confia/ui";
import type { ReactNode } from "react";
import { isPlainClick } from "../../../shared/layout/click.ts";
import { PageContent } from "../../../shared/layout/components/PageContent.tsx";

export interface LauncherModule {
  readonly id: string;
  /** Already translated. */
  readonly label: string;
  /** Where the module opens: its first visible entry. */
  readonly href: string;
  /** A decorative icon. */
  readonly icon: ReactNode;
  /** The color of the tile; the label, never the hue, names the module. */
  readonly accent?: IconTileProps["accent"];
}

export interface AppLauncherProps {
  /** Already translated. The level 1 heading of the page. */
  readonly title: string;
  readonly description: string;
  /** Already translated. Names the navigation of the tiles. */
  readonly navigationLabel: string;
  readonly modules: readonly LauncherModule[];
  /** Called on a plain click on a tile, which the caller turns into a navigation of the router. */
  readonly onNavigate: (href: string) => void;
  /** What the person sees when the account can open no module. */
  readonly empty: { readonly title: string; readonly description: string };
}

/**
 * The start page: one tile per module the session can open (docs/cortes/admin-web-app-launcher.md section 4.1). The tiles carry
 * no figures; each module has its own accent color, but the label identifies the module, never the color. Presentation only.
 */
export function AppLauncher({ title, description, navigationLabel, modules, onNavigate, empty }: AppLauncherProps) {
  return (
    <PageContent title={title} description={description}>
      {modules.length === 0 ? (
        <div className="mx-auto flex max-w-prose flex-col gap-1 px-6 py-10 text-center">
          <p className="text-base font-semibold text-text-primary">{empty.title}</p>
          <p className="text-sm text-text-secondary">{empty.description}</p>
        </div>
      ) : (
        <nav aria-label={navigationLabel} className="mx-auto w-full max-w-3xl py-6">
          {/* Centered rows of equal-width tiles: a short last row sits in the middle, not on the left. */}
          <ul className="flex flex-wrap justify-center gap-3 sm:gap-6">
            {modules.map((module) => (
              <li key={module.id} className="flex w-32 justify-center">
                <IconTile
                  label={module.label}
                  href={module.href}
                  icon={module.icon}
                  accent={module.accent}
                  size="lg"
                  renderLink={({ href, className, children, onClick }) => (
                    <a
                      href={href}
                      className={className}
                      onClick={(event) => {
                        onClick?.(event);
                        if (!isPlainClick(event)) return;
                        event.preventDefault();
                        onNavigate(href);
                      }}
                    >
                      {children}
                    </a>
                  )}
                />
              </li>
            ))}
          </ul>
        </nav>
      )}
    </PageContent>
  );
}
