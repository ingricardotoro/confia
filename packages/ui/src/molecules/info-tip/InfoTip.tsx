import { Info } from "lucide-react";
import { Popover as PopoverPrimitive } from "radix-ui";
import type { ReactNode } from "react";
import { IconButton } from "../../atoms/icon-button";
import { useUiText } from "../../i18n/use-ui-text";
import { cn } from "../../lib/cn";

export interface InfoTipProps {
  /** The label of the field the note explains. It completes the accessible name of the button. */
  label: string;
  /** The explanation. Never the only place of essential information (docs/ui-ux/02, Tooltip). */
  children: ReactNode;
  /** Where the note mounts. Defaults to the document body; stories and tests may scope it. */
  container?: HTMLElement | null;
  /** Opens the note on mount. For stories and tests that must show the open state. */
  defaultOpen?: boolean;
  className?: string;
}

// A toggletip: the note opens on click or Enter/Space, never on hover alone (WCAG 1.4.13 is met because
// the note is persistent, dismissible with Escape and hoverable). Built on the Radix Popover for the
// positioning, the portal and the dismissal, with three changes: the focus stays on the button (the
// note is read, not entered), the note is a `status` region so a screen reader announces it when it
// opens, and it is not a dialog, so it never competes with the real dialogs of the page.
export function InfoTip({ label, children, container, defaultOpen = false, className }: InfoTipProps) {
  const { t } = useUiText();

  return (
    <PopoverPrimitive.Root defaultOpen={defaultOpen}>
      {/* A press of the pointer does not move the focus: the field being filled keeps it, so its validation on blur cannot move the
          form between the press and the release and make the click miss the button. The keyboard still reaches the button with Tab. */}
      <PopoverPrimitive.Trigger
        asChild
        aria-haspopup={undefined}
        onMouseDown={(event) => {
          event.preventDefault();
        }}
      >
        <IconButton label={t("infoTip.label", { label })} variant="subtle" size="xs" className={cn("shrink-0", className)}>
          <Info className="size-4" />
        </IconButton>
      </PopoverPrimitive.Trigger>
      <PopoverPrimitive.Portal container={container ?? undefined}>
        <PopoverPrimitive.Content
          role="status"
          side="top"
          align="start"
          sideOffset={6}
          collisionPadding={8}
          onOpenAutoFocus={(event) => {
            event.preventDefault();
          }}
          onCloseAutoFocus={(event) => {
            event.preventDefault();
          }}
          className="z-(--z-popover) max-w-[min(20rem,calc(100vw-1rem))] rounded-md border border-border-subtle bg-bg-surface-elevated px-3 py-2 text-sm text-text-primary shadow-lg"
        >
          {children}
        </PopoverPrimitive.Content>
      </PopoverPrimitive.Portal>
    </PopoverPrimitive.Root>
  );
}
