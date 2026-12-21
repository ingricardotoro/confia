import { X } from "lucide-react";
import { Dialog as DialogPrimitive } from "radix-ui";
import { useRef, type ReactNode, type RefObject } from "react";
import { IconButton } from "../../atoms/icon-button";
import { useUiText } from "../../i18n/use-ui-text";
import { cn } from "../../lib/cn";

export interface SheetProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  /** Names the sheet. Required: a dialog without a name is announced as nothing. */
  title: string;
  /** Says what the sheet is for. Required too, so the sheet is always described. */
  description: string;
  /** The form or the detail. The first focusable control inside it receives the focus on open. */
  children: ReactNode;
  /** Actions row, for example the cancel and submit buttons of a form. It stays visible while the body scrolls. */
  footer?: ReactNode;
  /** Where the sheet mounts. Defaults to the document body; stories and tests may scope it. */
  container?: HTMLElement | null;
  className?: string;
  /** Width by purpose: `md` (28rem, default) a short form or detail, `lg` (40rem) a form with side-by-side fields. */
  size?: "md" | "lg";
  /** The control that receives the focus on open, instead of the first focusable one. */
  initialFocusRef?: RefObject<HTMLElement | null>;
}

// A side panel on the Radix Dialog, like Dialog: focus trapped, Escape closes, the page behind is inert
// and the focus returns to the control that opened it (it is remembered here because the sheet is
// controlled and Radix only returns the focus to its own Trigger). It keeps role="dialog" and its
// accessible name. Anchored to the right edge at full height; the header and the footer are pinned and
// the body is the only scroll area. It slides in with a transition from `starting:` styles, which a
// reduced-motion preference turns off.
const WIDTH = { md: "max-w-[28rem]", lg: "max-w-[40rem]" } as const;

export function Sheet({ open, onOpenChange, title, description, children, footer, container, className, size = "md", initialFocusRef }: SheetProps) {
  const { t } = useUiText();
  const opener = useRef<HTMLElement | null>(null);

  return (
    <DialogPrimitive.Root open={open} onOpenChange={onOpenChange}>
      <DialogPrimitive.Portal container={container ?? undefined}>
        <DialogPrimitive.Overlay className="fixed inset-0 z-(--z-overlay) bg-text-primary/40" />
        <DialogPrimitive.Content
          onOpenAutoFocus={(event) => {
            opener.current = document.activeElement instanceof HTMLElement ? document.activeElement : null;
            if (initialFocusRef?.current) {
              event.preventDefault();
              initialFocusRef.current.focus();
            }
          }}
          onCloseAutoFocus={(event) => {
            if (opener.current?.isConnected === true) {
              event.preventDefault();
              opener.current.focus();
            }
          }}
          className={cn(
            `fixed inset-y-0 right-0 z-(--z-modal) flex h-dvh w-full ${WIDTH[size]} flex-col overflow-hidden rounded-l-xl border-l border-border-subtle bg-bg-surface-elevated p-0 text-text-primary shadow-xl`,
            "transition-transform duration-(--duration-slow) ease-(--ease-decelerate) starting:translate-x-full motion-reduce:transition-none",
            className,
          )}
        >
          <div className="flex shrink-0 flex-col gap-0.5 border-b border-border-subtle bg-bg-surface-elevated pt-3.5 pr-12 pb-3 pl-4 sm:pl-5">
            <DialogPrimitive.Title className="text-base font-semibold">{title}</DialogPrimitive.Title>
            <DialogPrimitive.Description className="text-sm text-text-secondary">{description}</DialogPrimitive.Description>
          </div>
          <div
            className={cn(
              "min-h-0 flex-1 overflow-y-auto overscroll-contain px-4 pt-3 sm:px-5",
              footer === undefined ? "pb-4" : "pb-3",
            )}
          >
            {children}
          </div>
          {footer === undefined ? null : (
            <div className="flex shrink-0 flex-wrap justify-end gap-2 border-t border-border-subtle bg-bg-subtle px-4 py-2.5 sm:px-5">
              {footer}
            </div>
          )}
          <DialogPrimitive.Close asChild>
            <IconButton label={t("sheet.close")} variant="subtle" size="sm" className="absolute top-2.5 right-2.5">
              <X />
            </IconButton>
          </DialogPrimitive.Close>
        </DialogPrimitive.Content>
      </DialogPrimitive.Portal>
    </DialogPrimitive.Root>
  );
}
