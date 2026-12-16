import { NavigationMenu, type NavigationMenuItem, type NavigationMenuLinkProps } from "@confia/ui";
import { LayoutGrid, Menu, X } from "lucide-react";
import { useEffect, useId, useRef, useState, type ReactElement, type ReactNode } from "react";
import { isPlainClick } from "../../../shared/layout/click.ts";
import { useMediaQuery } from "../../../shared/layout/use-media-query.ts";

export interface ModuleBarProps {
  /** Already translated. The link back to the launcher. */
  readonly homeLabel: string;
  readonly homeHref: string;
  /** Whether the launcher is the page being shown. */
  readonly homeCurrent: boolean;
  /** Already translated. The name of the current module, or the product name when there is none. */
  readonly contextLabel: string;
  /** Already translated. Names the main navigation landmark. */
  readonly navigationLabel: string;
  /** Already translated. Names the group of the account area. */
  readonly accountLabel: string;
  /** The elements of the module, in order. Empty on the launcher and on a path that belongs to no module. */
  readonly items: readonly NavigationMenuItem[];
  /** The id of the link of the page being shown. */
  readonly currentId?: string | undefined;
  /** Called on a plain click on a link, which the caller turns into a navigation of the router. */
  readonly onNavigate: (href: string) => void;
  /** Already translated. The toggle of the panel that holds the items on a narrow screen. */
  readonly compactMenuLabels: { readonly open: string; readonly close: string };
  /** The account area (the sign out). Below 640 px, and when the bar has items, it moves to the end of the panel. */
  readonly account: ReactNode;
}

const FOCUS = "focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-module-bar-focus";
const BAR_LINK = `relative flex min-h-12 items-center gap-2 px-3 text-sm font-medium whitespace-nowrap text-module-bar-fg hover:bg-module-bar-hover-bg ${FOCUS}`;
// The current page is told by aria-current, a heavier weight and a 3 px bar, never by color alone (docs/ui-ux/07).
const BAR_CURRENT =
  "bg-module-bar-active-bg font-semibold text-module-bar-active-fg after:absolute after:inset-x-0 after:bottom-0 after:h-[3px] after:bg-module-bar-indicator after:content-['']";
const PANEL_LINK = `flex min-h-11 items-center px-4 text-sm text-module-bar-fg hover:bg-module-bar-hover-bg ${FOCUS}`;

/** The wide bar and the narrow one switch at the `lg` breakpoint; the account leaves the bar for the panel below `sm`. */
const WIDE = "(min-width: 1024px)";
const SMALL_UP = "(min-width: 640px)";

function linkOf(onNavigate: (href: string) => void) {
  // The links of the menu and the Home link are plain anchors: a modified click keeps its browser meaning.
  return ({ href, className, children, onClick, ...rest }: NavigationMenuLinkProps): ReactElement => (
    <a
      href={href}
      className={className}
      {...rest}
      onClick={(event) => {
        onClick(event);
        if (!isPlainClick(event)) return;
        event.preventDefault();
        onNavigate(href);
      }}
    >
      {children}
    </a>
  );
}

function CompactPanel({
  id,
  items,
  currentId,
  onNavigate,
  account,
}: Pick<ModuleBarProps, "items" | "currentId" | "onNavigate"> & { readonly id: string; readonly account: ReactNode }) {
  const render = linkOf(onNavigate);
  const link = (item: { id: string; label: string; href: string }) =>
    render({
      href: item.href,
      className: [PANEL_LINK, item.id === currentId ? BAR_CURRENT : ""].join(" "),
      children: item.label,
      "aria-current": item.id === currentId ? "page" : undefined,
      onClick: () => undefined,
    });
  return (
    <div id={id} className="border-t border-module-bar-border pb-2">
      <ul className="flex flex-col">
        {items.map((item) =>
          item.kind === "link" ? (
            <li key={item.id}>{link(item)}</li>
          ) : (
            <GroupSection key={item.id} label={item.label}>
              {item.links.map((entry) => (
                <li key={entry.id}>{link(entry)}</li>
              ))}
            </GroupSection>
          ),
        )}
      </ul>
      {account === null ? null : <div className="mt-2 border-t border-module-bar-border px-3 pt-2">{account}</div>}
    </div>
  );
}

function GroupSection({ label, children }: { readonly label: string; readonly children: ReactNode }) {
  const labelId = useId();
  return (
    <li className="flex flex-col pt-2">
      <span id={labelId} className="px-4 pb-1 text-xs font-semibold tracking-caps text-module-bar-fg uppercase">
        {label}
      </span>
      <ul aria-labelledby={labelId} className="flex flex-col">
        {children}
      </ul>
    </li>
  );
}

/**
 * The bar of the signed in shell (docs/cortes/admin-web-app-launcher.md sections 4 and 5): a way back to the launcher, the name of
 * the module and its elements, and the account area. Wide, the elements are a disclosure navigation that opens on hover;
 * below 1024 px they fold into a panel the person opens, which pushes the page and never covers it. Presentation only.
 */
export function ModuleBar({
  homeLabel,
  homeHref,
  homeCurrent,
  contextLabel,
  navigationLabel,
  accountLabel,
  items,
  currentId,
  onNavigate,
  compactMenuLabels,
  account,
}: ModuleBarProps) {
  const wide = useMediaQuery(WIDE);
  const smallUp = useMediaQuery(SMALL_UP);
  const [open, setOpen] = useState(false);
  const panelId = useId();
  const toggle = useRef<HTMLButtonElement>(null);
  const hasItems = items.length > 0;
  const compact = !wide && hasItems;
  const panelOpen = compact && open;
  const accountInPanel = compact && !smallUp;

  // Escape closes the panel and gives the focus back to its toggle. It also closes when the screen widens.
  useEffect(() => {
    if (!panelOpen) return;
    const onKey = (event: KeyboardEvent) => {
      if (event.key !== "Escape") return;
      setOpen(false);
      toggle.current?.focus();
    };
    document.addEventListener("keydown", onKey);
    return () => {
      document.removeEventListener("keydown", onKey);
    };
  }, [panelOpen]);

  const navigate = (href: string) => {
    setOpen(false);
    onNavigate(href);
  };

  return (
    <header className="relative print:hidden shrink-0 border-b border-module-bar-border bg-module-bar-bg text-module-bar-fg">
      <nav aria-label={navigationLabel}>
        <div className={["flex min-h-12 items-stretch", accountInPanel ? "" : "pr-40 sm:pr-56"].join(" ")}>
          {linkOf(navigate)({
            href: homeHref,
            className: [BAR_LINK, homeCurrent ? BAR_CURRENT : ""].join(" "),
            children: (
              <>
                <LayoutGrid aria-hidden="true" className="size-4 shrink-0" />
                {homeLabel}
              </>
            ),
            "aria-current": homeCurrent ? "page" : undefined,
            onClick: () => undefined,
          })}
          <span className="flex min-w-0 items-center border-l border-module-bar-border px-3 text-base font-semibold text-module-bar-fg">
            <span className="truncate">{contextLabel}</span>
          </span>
          {hasItems && wide ? (
            <NavigationMenu label={contextLabel} items={items} {...(currentId === undefined ? {} : { currentId })} renderLink={linkOf(navigate)} tone="brand" />
          ) : null}
          {compact ? (
            <button
              ref={toggle}
              type="button"
              aria-expanded={open}
              aria-controls={open ? panelId : undefined}
              onClick={() => {
                setOpen((value) => !value);
              }}
              className={`ml-auto flex min-h-12 items-center gap-2 px-3 text-sm font-medium text-module-bar-fg hover:bg-module-bar-hover-bg ${FOCUS}`}
            >
              {open ? <X aria-hidden="true" className="size-4" /> : <Menu aria-hidden="true" className="size-4" />}
              {open ? compactMenuLabels.close : compactMenuLabels.open}
            </button>
          ) : null}
        </div>
        {panelOpen ? <CompactPanel id={panelId} items={items} currentId={currentId} onNavigate={navigate} account={accountInPanel ? account : null} /> : null}
      </nav>
      {accountInPanel ? null : (
        <div role="group" aria-label={accountLabel} className="absolute top-0 right-0 flex h-12 items-center gap-3 px-3">
          {account}
        </div>
      )}
    </header>
  );
}
