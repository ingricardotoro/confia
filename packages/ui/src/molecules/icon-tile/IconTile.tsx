import type { MouseEventHandler, ReactElement, ReactNode } from "react";
import { cn } from "../../lib/cn";
import { focusRing } from "../../lib/focus-ring";

export interface IconTileLinkProps {
  href: string;
  className: string;
  children: ReactNode;
  onClick?: MouseEventHandler<HTMLAnchorElement>;
}

export interface IconTileProps {
  /** Already translated. Names the link; shown under the icon, up to two lines. */
  label: string;
  href: string;
  /** A decorative icon, for example a lucide-react element. The tile hides it from assistive technology. */
  icon: ReactNode;
  /** `md` is the launcher tile (64 px box); `sm` a compact one (48 px box). */
  size?: "md" | "sm";
  /**
   * Draws the link. The default is a plain anchor; an application passes its router link here
   * (packages/ui never imports a router).
   */
  renderLink?: (props: IconTileLinkProps) => ReactElement;
  className?: string;
}

const BOX = {
  md: "size-16 rounded-xl [&_svg]:size-8",
  sm: "size-12 rounded-lg [&_svg]:size-6",
} as const;

function renderAnchor({ href, className, children, onClick }: IconTileLinkProps): ReactElement {
  return (
    <a href={href} className={className} onClick={onClick}>
      {children}
    </a>
  );
}

// A module of the home launcher (docs/cortes/admin-web-app-launcher.md sections 4.1 and 8.5): one
// colour for every tile, so the label and not the hue identifies the module.
export function IconTile({ label, href, icon, size = "md", renderLink = renderAnchor, className }: IconTileProps) {
  return renderLink({
    href,
    className: cn(
      "group flex min-h-28 min-w-26 flex-col items-center gap-2 rounded-lg border border-transparent p-3 text-center",
      "transition-[background-color,border-color,box-shadow] duration-(--duration-base) ease-standard motion-reduce:transition-none",
      "hover:border-border-subtle hover:bg-bg-surface hover:shadow-md",
      focusRing,
      className,
    ),
    children: (
      <>
        <span
          aria-hidden="true"
          className={cn(
            "flex shrink-0 items-center justify-center bg-launcher-icon-bg text-launcher-icon-fg shadow-sm",
            BOX[size],
          )}
        >
          {icon}
        </span>
        <span className="line-clamp-2 text-sm font-medium text-text-primary">{label}</span>
      </>
    ),
  });
}
