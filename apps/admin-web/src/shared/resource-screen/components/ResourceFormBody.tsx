import { Alert, Button, FormErrorSummary } from "@confia/ui";
import type { ReactNode, Ref, SyntheticEvent } from "react";
import { useAdminText } from "../../../i18n/use-admin-text.ts";

/** What a form container needs of the form behind it. Texts arrive already translated. */
export interface ResourceFormView {
  readonly summary: readonly { readonly controlId: string; readonly message: string }[];
  readonly alert?: { readonly message: string; readonly traceId?: string };
  /** The wait after a 429, already translated. It is outside every live region: a number that changes each second must not be announced. */
  readonly countdown?: { readonly remaining: string };
  /** The one polite region of the form: the wait while the request is in flight, or nothing. */
  readonly liveMessage: string;
  readonly submitting: boolean;
  readonly summaryRef: Ref<HTMLDivElement>;
  readonly alertRef: Ref<HTMLDivElement>;
  readonly onSubmit: (event: SyntheticEvent) => void;
}

export interface ResourceFormBodyProps {
  readonly formId: string;
  readonly form: ResourceFormView;
  /** The fields, in one column. */
  readonly children: ReactNode;
  readonly formRef?: Ref<HTMLFormElement>;
}

/**
 * The form inside a dialog or a side panel: the error summary after a failed submit, the alert of a failure the fields do not explain, the wait after
 * a 429, the fields, and the one polite region. It is shared so the two containers of a form behave the same.
 */
export function ResourceFormBody({ formId, form: { summary, alert, countdown, liveMessage, summaryRef, alertRef, onSubmit }, children, formRef }: ResourceFormBodyProps) {
  const { t } = useAdminText();

  return (
    <form id={formId} ref={formRef} noValidate onSubmit={onSubmit} className="flex flex-col gap-3">
      <FormErrorSummary ref={summaryRef} errors={summary} />
      {alert === undefined ? null : (
        <Alert ref={alertRef} variant="destructive">
          <p>{alert.message}</p>
          {alert.traceId === undefined ? null : <p className="mt-1">{t("resource.trace", { traceId: alert.traceId })}</p>}
        </Alert>
      )}
      {countdown === undefined ? null : <p className="text-sm text-text-secondary">{countdown.remaining}</p>}
      {children}
      <p aria-live="polite" aria-atomic="true" className="text-sm text-text-secondary">
        {liveMessage}
      </p>
    </form>
  );
}

export interface ResourceFormActionsProps {
  readonly formId: string;
  readonly submitLabel: string;
  readonly submitting: boolean;
  readonly submitVariant?: "primary" | "destructive" | "success";
  readonly onClose: () => void;
}

/** Cancel and submit. The submit button belongs to the form by id, so it can live in a footer outside the `<form>`; it is never disabled for being invalid. */
export function ResourceFormActions({ formId, submitLabel, submitting, submitVariant = "primary", onClose }: ResourceFormActionsProps) {
  const { t } = useAdminText();

  return (
    <>
      <Button variant="secondary" size="sm" disabled={submitting} onClick={onClose}>
        {t("resource.cancel")}
      </Button>
      <Button type="submit" size="sm" variant={submitVariant} form={formId} loading={submitting}>
        {submitLabel}
      </Button>
    </>
  );
}
