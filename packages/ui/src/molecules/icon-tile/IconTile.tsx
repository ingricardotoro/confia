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
  /** `lg` is the launcher tile (80 px box); `md` a 64 px box; `sm` a compact one (48 px box). */
  size?: "lg" | "md" | "sm";
  /**
   * The color of the icon box, one per module of the launcher (design note section 11). The
   * label names the module; the hue only helps to find it again. Omitted, the box takes the primary.
   */
  accent?: IconTileAccent | undefined;
  /**
   * Draws the link. The default is a plain anchor; an application passes its router link here
   * (packages/ui never imports a router).
   */
  renderLink?: (props: IconTileLinkProps) => ReactElement;
  className?: string;
}

export type IconTileAccent = "teal" | "amber" | "sapphire" | "rose" | "slate";

const ACCENT_BG: Record<IconTileAccent, string> = {
  teal: "bg-launcher-accent-teal",
  amber: "bg-launcher-accent-amber",
  sapphire: "bg-launcher-accent-sapphire",
  rose: "bg-launcher-accent-rose",
  slate: "bg-launcher-accent-slate",
};

const TILE = {
  lg: "min-h-32 min-w-30",
  md: "min-h-28 min-w-26",
  sm: "min-h-28 min-w-26",
} as const;

const BOX = {
  lg: "size-20 rounded-2xl [&_svg]:size-10",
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

// A module of the home launcher (docs/cortes/admin-web-app-launcher.md sections 4.1, 8.5 and 11): each
// module may take its own accent, but the label and not the hue identifies the module.
export function IconTile({ label, href, icon, size = "md", accent, renderLink = renderAnchor, className }: IconTileProps) {
  return renderLink({
    href,
    className: cn(
      "group flex flex-col items-center gap-2 rounded-lg border border-transparent p-3 text-center",
      "transition-[background-color,border-color,box-shadow] duration-(--duration-base) ease-standard motion-reduce:transition-none",
      "hover:border-border-subtle hover:bg-bg-surface hover:shadow-md",
      TILE[size],
      focusRing,
      className,
    ),
    children: (
      <>
        <span
          aria-hidden="true"
          className={cn(
            "flex shrink-0 items-center justify-center text-launcher-icon-fg shadow-sm",
            accent === undefined ? "bg-launcher-icon-bg" : ACCENT_BG[accent],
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
