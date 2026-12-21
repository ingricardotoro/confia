import { Dialog } from "@confia/ui";
import { useId, type ReactNode } from "react";
import { ResourceFormActions, ResourceFormBody, type ResourceFormView } from "./ResourceFormBody.tsx";

export type { ResourceFormView } from "./ResourceFormBody.tsx";

export interface ResourceFormDialogProps {
  readonly title: string;
  readonly description: string;
  readonly submitLabel: string;
  readonly form: ResourceFormView;
  readonly onClose: () => void;
  /** Width of the dialog by purpose; a form of short fields keeps the default. */
  readonly size?: "sm" | "md" | "lg";
  /** The colour of the submit button follows its action: the brand blue by default, red for an irreversible one, green for a positive state change. */
  readonly submitVariant?: "primary" | "destructive" | "success";
  /** The fields, in one column. */
  readonly children: ReactNode;
}

/**
 * A create or edit form in a dialog (docs/ui-ux/04, section 4): the error summary after a failed submit, the
 * alert of a failure the fields do not explain, one column of fields, and a submit button that is never disabled for
 * being invalid. While the request is in flight the dialog does not close, so the answer is never lost.
 */
export function ResourceFormDialog({ title, description, submitLabel, form, onClose, size = "md", submitVariant = "primary", children }: ResourceFormDialogProps) {
  const formId = useId();

  return (
    <Dialog
      open
      onOpenChange={(open) => {
        if (!open && !form.submitting) onClose();
      }}
      size={size}
      title={title}
      description={description}
      footer={<ResourceFormActions formId={formId} submitLabel={submitLabel} submitting={form.submitting} submitVariant={submitVariant} onClose={onClose} />}
    >
      <ResourceFormBody formId={formId} form={form}>
        {children}
      </ResourceFormBody>
    </Dialog>
  );
}
