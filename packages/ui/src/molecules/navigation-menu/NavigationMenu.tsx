import { ChevronDown } from "lucide-react";
import {
  useCallback,
  useEffect,
  useId,
  useRef,
  useState,
  type KeyboardEvent,
  type MouseEvent,
  type MouseEventHandler,
  type PointerEvent,
  type ReactElement,
  type ReactNode,
} from "react";
import { cn } from "../../lib/cn";

export interface NavigationMenuLink {
  id: string;
  /** Already translated. */
  label: string;
  href: string;
}

export type NavigationMenuItem =
  | ({ kind: "link" } & NavigationMenuLink)
  | {
      kind: "group";
      id: string;
      /** Already translated. Names the trigger and its panel. */
      label: string;
      links: readonly NavigationMenuLink[];
    };

/** What a link of the menu receives; the application spreads it on its own link component. */
export interface NavigationMenuLinkProps {
  href: string;
  className: string;
  children: ReactNode;
  "aria-current"?: "page" | undefined;
  /** Closes the panel that holds the link. Call it from the click handler of a custom link. */
  onClick: MouseEventHandler<HTMLAnchorElement>;
}

export interface NavigationMenuProps {
  /** Names the navigation landmark, already translated. */
  label: string;
  items: readonly NavigationMenuItem[];
  /** The `id` of the link of the page being shown, in the bar or inside a panel. */
  currentId?: string;
  /**
   * Draws a link. The default is a plain anchor; an application passes its router link here so a
   * click navigates without a reload (packages/ui never imports a router).
   */
  renderLink?: (props: NavigationMenuLinkProps) => ReactElement;
  /** `brand` is the module bar (docs/cortes/admin-web-app-launcher.md section 8.4); `surface` a plain bar. */
  tone?: "brand" | "surface";
  /** Pointer rest time over a trigger before its panel opens. */
  openDelayMs?: number;
  /** Time after the pointer leaves the trigger and the panel before the panel closes. */
  closeDelayMs?: number;
  className?: string;
}

const TONES = {
  brand: {
    item: "text-module-bar-fg hover:bg-module-bar-hover-bg focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-module-bar-focus",
    open: "bg-module-bar-hover-bg",
    current: "bg-module-bar-active-bg font-semibold text-module-bar-active-fg",
    indicator: "after:bg-module-bar-indicator",
  },
  surface: {
    item: "text-text-primary hover:bg-bg-hover focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-border-focus",
    open: "bg-bg-hover",
    current: "bg-primary-soft-bg font-semibold text-primary-soft-fg",
    indicator: "after:bg-primary",
  },
} as const;

const ITEM_BASE = "relative flex h-full min-h-12 items-center gap-1 px-3 text-sm font-medium whitespace-nowrap";
// The 3 px bar under the current item: the current page is never told by color alone (docs/ui-ux/07).
const INDICATOR = "after:absolute after:inset-x-0 after:bottom-0 after:h-[3px] after:content-['']";
const PANEL =
  "absolute top-full left-0 z-(--z-dropdown) min-w-56 rounded-b-md border border-border-subtle bg-bg-surface py-1 shadow-md " +
  "transition-[opacity,translate] duration-(--duration-fast) ease-decelerate starting:-translate-y-1 starting:opacity-0 motion-reduce:transition-none";
const PANEL_LINK =
  "flex h-9 items-center border-l-[3px] px-3 text-sm text-text-primary hover:bg-bg-hover " +
  "focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-border-focus";
const PANEL_LINK_CURRENT = "border-primary bg-primary-soft-bg font-semibold text-primary-soft-fg";

function renderAnchor({ href, className, children, onClick, ...rest }: NavigationMenuLinkProps): ReactElement {
  return (
    <a href={href} className={className} onClick={onClick} {...rest}>
      {children}
    </a>
  );
}

// Calls the application link as a component, so its render function is never run inside the one of the menu.
function LinkSlot({ render, ...props }: NavigationMenuLinkProps & { render: (props: NavigationMenuLinkProps) => ReactElement }) {
  return render(props);
}

const isTouch = (event: PointerEvent): boolean => event.pointerType === "touch";

/** The links of a panel, in document order, read from the DOM by the id of the panel. */
function linksIn(panelElementId: string): HTMLElement[] {
  return Array.from(document.getElementById(panelElementId)?.querySelectorAll<HTMLElement>("a[href]") ?? []);
}

/**
 * Horizontal navigation whose groups open a panel of links (WAI-ARIA disclosure navigation, not an
 * application menu: no menu or menuitem roles). Triggers never navigate, so a tap has one meaning.
 * Hover opens after a short rest and closes after a grace period; a click pins the panel; Escape
 * closes and returns the focus to the trigger (WCAG 1.4.13). Presentational: no router, no text.
 *
 * Built without the Radix NavigationMenu on purpose: it hardcodes a 150 ms close delay and closes
 * the panel on the click that follows a hover, and the design asks for 300 ms and pinning.
 */
export function NavigationMenu({
  label,
  items,
  currentId,
  renderLink = renderAnchor,
  tone = "brand",
  openDelayMs = 150,
  closeDelayMs = 300,
  className,
}: NavigationMenuProps) {
  const baseId = useId();
  const [openId, setOpenId] = useState<string | null>(null);
  const rootRef = useRef<HTMLElement>(null);
  const openTimer = useRef<number | undefined>(undefined);
  const closeTimer = useRef<number | undefined>(undefined);
  const pinned = useRef(false);
  const focusFirstOnOpen = useRef(false);
  const styles = TONES[tone];

  const triggerId = (id: string) => `${baseId}-trigger-${id}`;
  const panelId = (id: string) => `${baseId}-panel-${id}`;
  const panelLinks = (id: string): HTMLElement[] => linksIn(panelId(id));

  const clearTimers = useCallback(() => {
    window.clearTimeout(openTimer.current);
    window.clearTimeout(closeTimer.current);
  }, []);

  const close = useCallback(() => {
    clearTimers();
    pinned.current = false;
    setOpenId(null);
  }, [clearTimers]);

  const open = useCallback(
    (id: string, pin: boolean) => {
      clearTimers();
      pinned.current = pin;
      setOpenId(id);
    },
    [clearTimers],
  );

  useEffect(() => clearTimers, [clearTimers]);

  useEffect(() => {
    if (openId === null) return;
    const dismissOutside = (event: globalThis.PointerEvent) => {
      if (event.target instanceof Node && rootRef.current?.contains(event.target) !== true) close();
    };
    // Escape dismisses wherever the focus is, so a panel opened by hover closes without moving the
    // pointer (WCAG 1.4.13); the focus returns to the trigger only when it was inside the menu.
    const dismissWithEscape = (event: globalThis.KeyboardEvent) => {
      if (event.key !== "Escape") return;
      event.preventDefault();
      if (rootRef.current?.contains(document.activeElement) === true) {
        document.getElementById(`${baseId}-trigger-${openId}`)?.focus();
      }
      close();
    };
    document.addEventListener("pointerdown", dismissOutside);
    document.addEventListener("keydown", dismissWithEscape);
    return () => {
      document.removeEventListener("pointerdown", dismissOutside);
      document.removeEventListener("keydown", dismissWithEscape);
    };
  }, [openId, close, baseId]);

  useEffect(() => {
    if (openId === null || !focusFirstOnOpen.current) return;
    focusFirstOnOpen.current = false;
    linksIn(`${baseId}-panel-${openId}`)[0]?.focus();
  }, [openId, baseId]);

  function handlePointerEnter(event: PointerEvent, id: string) {
    if (isTouch(event)) return;
    window.clearTimeout(closeTimer.current);
    if (openId === id) return;
    window.clearTimeout(openTimer.current);
    if (openId !== null) {
      open(id, false);
      return;
    }
    openTimer.current = window.setTimeout(() => {
      open(id, false);
    }, openDelayMs);
  }

  function handlePointerLeave(event: PointerEvent, id: string) {
    if (isTouch(event)) return;
    window.clearTimeout(openTimer.current);
    if (openId !== id || pinned.current) return;
    window.clearTimeout(closeTimer.current);
    closeTimer.current = window.setTimeout(close, closeDelayMs);
  }

  function handleTriggerClick(event: MouseEvent, id: string) {
    if (openId !== id) {
      open(id, true);
      return;
    }
    // A keyboard activation (detail 0) toggles; a pointer click on a hover-opened panel pins it.
    if (event.detail === 0 || pinned.current) {
      close();
      return;
    }
    pinned.current = true;
  }

  function handleTriggerKeyDown(event: KeyboardEvent, id: string) {
    if (event.key !== "ArrowDown") return;
    event.preventDefault();
    if (openId === id) {
      panelLinks(id)[0]?.focus();
      return;
    }
    focusFirstOnOpen.current = true;
    open(id, true);
  }

  function handlePanelKeyDown(event: KeyboardEvent, id: string) {
    const links = panelLinks(id);
    const index = links.findIndex((link) => link === document.activeElement);
    const target = {
      ArrowDown: links[Math.min(index + 1, links.length - 1)],
      ArrowUp: links[Math.max(index - 1, 0)],
      Home: links[0],
      End: links[links.length - 1],
    }[event.key];
    if (target === undefined) return;
    event.preventDefault();
    target.focus();
  }

  const linkProps = (link: NavigationMenuLink, className: string): NavigationMenuLinkProps => ({
    href: link.href,
    className,
    children: link.label,
    "aria-current": link.id === currentId ? "page" : undefined,
    onClick: close,
  });

  return (
    <nav ref={rootRef} aria-label={label} className={cn("h-full", className)}>
      <ul className="flex h-full min-h-12 items-stretch">
        {items.map((item) => {
          if (item.kind === "link") {
            const current = item.id === currentId;
            return (
              <li key={item.id} className="flex">
                <LinkSlot
                  render={renderLink}
                  {...linkProps(item, cn(ITEM_BASE, styles.item, current && [styles.current, INDICATOR, styles.indicator]))}
                />
              </li>
            );
          }
          const isOpen = openId === item.id;
          const holdsCurrent = item.links.some((link) => link.id === currentId);
          return (
            <li
              key={item.id}
              className="relative flex"
              onPointerEnter={(event) => {
                handlePointerEnter(event, item.id);
              }}
              onPointerLeave={(event) => {
                handlePointerLeave(event, item.id);
              }}
              onBlur={(event) => {
                const next = event.relatedTarget;
                if (isOpen && next instanceof Node && !event.currentTarget.contains(next)) close();
              }}
            >
              <button
                type="button"
                id={triggerId(item.id)}
                aria-expanded={isOpen}
                aria-controls={isOpen ? panelId(item.id) : undefined}
                aria-current={holdsCurrent ? "true" : undefined}
                onClick={(event) => {
                  handleTriggerClick(event, item.id);
                }}
                onKeyDown={(event) => {
                  handleTriggerKeyDown(event, item.id);
                }}
                className={cn(
                  ITEM_BASE,
                  styles.item,
                  isOpen && styles.open,
                  holdsCurrent && [styles.current, INDICATOR, styles.indicator],
                )}
              >
                {item.label}
                <ChevronDown
                  aria-hidden="true"
                  className={cn("size-4 shrink-0 transition-transform duration-(--duration-fast) motion-reduce:transition-none", isOpen && "rotate-180")}
                />
              </button>
              {isOpen ? (
                <ul
                  id={panelId(item.id)}
                  aria-label={item.label}
                  className={PANEL}
                  onKeyDown={(event) => {
                    handlePanelKeyDown(event, item.id);
                  }}
                >
                  {item.links.map((link) => (
                    <li key={link.id}>
                      <LinkSlot
                        render={renderLink}
                        {...linkProps(link, cn(PANEL_LINK, link.id === currentId ? PANEL_LINK_CURRENT : "border-transparent"))}
                      />
                    </li>
                  ))}
                </ul>
              ) : null}
            </li>
          );
        })}
      </ul>
    </nav>
  );
}
