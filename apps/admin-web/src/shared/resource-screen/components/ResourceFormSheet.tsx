import { Sheet } from "@confia/ui";
import { useId, useMemo, useRef, type ReactNode, type RefObject } from "react";
import { ResourceFormActions, ResourceFormBody, type ResourceFormView } from "./ResourceFormBody.tsx";

export interface ResourceFormSheetProps {
  readonly title: string;
  readonly description: string;
  readonly submitLabel: string;
  readonly form: ResourceFormView;
  readonly onClose: () => void;
  /** Width of the panel by purpose: `md` for a form of one column, `lg` when it has side-by-side fields. */
  readonly size?: "md" | "lg";
  /** The colour of the submit button follows its action: the brand blue by default, red for an irreversible one, green for a positive state change. */
  readonly submitVariant?: "primary" | "destructive" | "success";
  /** The fields, in one column. */
  readonly children: ReactNode;
}

const FIRST_CONTROL = "input:not([type='hidden']):not([disabled]), select:not([disabled]), textarea:not([disabled])";

/**
 * A create or edit form in a side panel on the right (docs/ui-ux/02, Sheet), for a record that is registered without leaving the list behind it. It
 * does for the panel what `ResourceFormDialog` does for the dialog, with the same `ResourceFormView`: the error summary after a failed submit, the alert, one
 * column of fields, and a submit button that is never disabled for being invalid. While the request is in flight the panel does not close.
 */
export function ResourceFormSheet({ title, description, submitLabel, form, onClose, size = "md", submitVariant = "primary", children }: ResourceFormSheetProps) {
  const formId = useId();
  const formRef = useRef<HTMLFormElement>(null);
  // The focus goes to the first field and not to the first tabbable thing, which would be the information button of that field. The panel reads
  // `current` when it opens, after the form is mounted, so a getter finds the field then.
  const firstControl = useMemo<RefObject<HTMLElement | null>>(
    () => ({
      get current() {
        return formRef.current?.querySelector<HTMLElement>(FIRST_CONTROL) ?? null;
      },
    }),
    [],
  );

  return (
    <Sheet
      open
      onOpenChange={(open) => {
        if (!open && !form.submitting) onClose();
      }}
      size={size}
      title={title}
      description={description}
      initialFocusRef={firstControl}
      footer={<ResourceFormActions formId={formId} submitLabel={submitLabel} submitting={form.submitting} submitVariant={submitVariant} onClose={onClose} />}
    >
      <ResourceFormBody formId={formId} formRef={formRef} form={form}>
        {children}
      </ResourceFormBody>
    </Sheet>
  );
}
