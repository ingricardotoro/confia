import { X } from "lucide-react";
import { Dialog as DialogPrimitive } from "radix-ui";
import { useRef, type ReactNode, type RefObject } from "react";
import { IconButton } from "../../atoms/icon-button";
import { useUiText } from "../../i18n/use-ui-text";
import { cn } from "../../lib/cn";

export interface DialogProps {
  open: boolean;
  onOpenChange: (open: boolean) => void;
  /** Names the dialog. Required: a dialog without a name is announced as nothing. */
  title: string;
  /** Says what the dialog is for. Required too, so the dialog is always described. */
  description: string;
  /** The form or content. The first focusable control inside it receives the focus on open. */
  children: ReactNode;
  /** Actions row, for example the cancel and submit buttons of a form. */
  footer?: ReactNode;
  /** Where the dialog mounts. Defaults to the document body; stories and tests may scope it. */
  container?: HTMLElement | null;
  className?: string;
  /** Width by purpose: `sm` (28rem) a confirmation, `md` (34rem, default) a form, `lg` (44rem) a wide form or detail dialog. */
  size?: "sm" | "md" | "lg";
  /**
   * The control that receives the focus on open, instead of the first focusable one. For a dialog whose first
   * control is the risky one (docs/ui-ux/04, section 8.2, rule 2: Cancel takes the initial focus at F3 and F4).
   */
  initialFocusRef?: RefObject<HTMLElement | null>;
}

// A modal dialog on Radix: focus is trapped inside, Escape closes it, the page behind is inert and the
// focus returns to the control that opened it. The close button comes after the content in the DOM so
// that opening a form puts the focus on its first field and not on the corner button; it is placed in
// the corner by CSS. Layout: the header and the footer are pinned and the body is the only scroll area,
// so moving the focus to a control deep in a long form never scrolls the title out of view. On a very
// short viewport (20rem) the panel itself scrolls instead, with a static header and footer.
const WIDTH = { sm: "max-w-[28rem]", md: "max-w-[34rem]", lg: "max-w-[44rem]" } as const;

export function Dialog({ open, onOpenChange, title, description, children, footer, container, className, size = "md", initialFocusRef }: DialogProps) {
  const { t } = useUiText();
  // Radix returns the focus only to its own Trigger. This dialog is controlled, so whatever control
  // opened it (a button, a row action) is remembered here and gets the focus back on close.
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
            `fixed top-1/2 left-1/2 z-(--z-overlay) flex max-h-[90vh] w-[calc(100vw-2rem)] ${WIDTH[size]} -translate-x-1/2 -translate-y-1/2 flex-col overflow-hidden rounded-lg border border-border-subtle bg-bg-surface-elevated p-0 text-text-primary shadow-xl supports-[height:1dvh]:max-h-[90dvh] [@media(max-height:20rem)]:overflow-y-auto`,
            className,
          )}
        >
          <div className="flex shrink-0 flex-col gap-0.5 border-b border-border-subtle bg-bg-surface-elevated pt-3.5 pr-12 pb-3 pl-4 sm:pl-5">
            <DialogPrimitive.Title className="text-base font-semibold">{title}</DialogPrimitive.Title>
            <DialogPrimitive.Description className="text-sm text-text-secondary">{description}</DialogPrimitive.Description>
          </div>
          <div
            className={cn(
              "min-h-0 flex-1 overflow-y-auto overscroll-contain px-4 sm:px-5 [@media(max-height:20rem)]:overflow-visible",
              "pt-3",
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
            <IconButton label={t("dialog.close")} variant="subtle" size="sm" className="absolute top-2.5 right-2.5">
              <X />
            </IconButton>
          </DialogPrimitive.Close>
        </DialogPrimitive.Content>
      </DialogPrimitive.Portal>
    </DialogPrimitive.Root>
  );
}
