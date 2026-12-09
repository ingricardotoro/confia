import { useId, useRef, useState, type ReactNode, type Ref, type SyntheticEvent } from "react";
import { Button } from "../../atoms/button";
import { Input } from "../../atoms/input";
import { useUiText } from "../../i18n/use-ui-text";
import { Alert } from "../alert";
import { Dialog } from "../dialog";
import { FormField } from "../form-field";

export interface DestructiveConfirmDialogProps {
  open: boolean;
  /** Names the action: what is about to be done, not "are you sure". */
  title: string;
  /** A short sentence for the header: what the dialog is for. */
  description: string;
  /** What will happen exactly, without euphemisms (docs/ui-ux/04, section 8.2). It is always visible, never behind a control. */
  consequence: string;
  /** The word the person must type, exactly as written here, to enable the confirm button. Uppercase, in Spanish. */
  confirmationWord: string;
  /** The confirm button names the action. */
  confirmLabel: string;
  /** Defaults to the common.cancel entry of the catalog. */
  cancelLabel?: string;
  /** The request is in flight: the button is busy, the dialog cannot be dismissed and the answer is never lost. */
  submitting?: boolean;
  /** A refusal of the server, already translated. It is announced and stays until the next attempt. */
  error?: string;
  /** A second line of the refusal, such as the trace reference, already translated. */
  errorDetail?: string;
  /** Lets the caller move the focus to the refusal after a failed attempt. */
  errorRef?: Ref<HTMLDivElement>;
  /** What is happening while the request is in flight, already translated. It sits in the one polite live region of the dialog. */
  statusMessage?: string;
  /** Called only when the word matches and nothing is in flight. */
  onConfirm: (event: SyntheticEvent) => void;
  onCancel: () => void;
  /** What the person is deciding, restated: the reason, the amount, whom it is about. Shown between the consequence and the word. */
  children?: ReactNode;
  /** Where the dialog mounts; stories and tests may scope it. */
  container?: HTMLElement | null;
}

// F4 of the friction scale (docs/ui-ux/04, section 8): the confirm button stays disabled until the word matches
// exactly, which is the one allowed exception to never disabling a submit, because the reason is written right
// above it (the help of the field). Cancel takes the initial focus, so Enter on open never confirms. The word is
// compared as typed: no trimming and no case folding. The typed text is forgotten when the dialog closes.
export function DestructiveConfirmDialog({
  open,
  title,
  description,
  consequence,
  confirmationWord,
  confirmLabel,
  cancelLabel,
  submitting = false,
  error,
  errorDetail,
  errorRef,
  statusMessage,
  onConfirm,
  onCancel,
  children,
  container,
}: DestructiveConfirmDialogProps) {
  const { t } = useUiText();
  const formId = useId();
  const cancelRef = useRef<HTMLButtonElement>(null);
  const [typed, setTyped] = useState("");
  // An empty word would make the friction vanish: the dialog then never confirms.
  const ready = confirmationWord.length > 0 && typed === confirmationWord;
  const hasError = error !== undefined && error.trim() !== "";

  // Forgets the word as the dialog closes, adjusting the state during the render (not in an effect).
  const [wasOpen, setWasOpen] = useState(open);
  if (wasOpen !== open) {
    setWasOpen(open);
    if (!open) setTyped("");
  }

  function handleSubmit(event: SyntheticEvent) {
    event.preventDefault();
    if (!ready || submitting) return;
    onConfirm(event);
  }

  return (
    <Dialog
      open={open}
      onOpenChange={(next) => {
        if (!next && !submitting) onCancel();
      }}
      size="md"
      title={title}
      description={description}
      {...(container === undefined ? {} : { container })}
      initialFocusRef={cancelRef}
      footer={
        <>
          <Button ref={cancelRef} variant="secondary" size="sm" disabled={submitting} onClick={onCancel}>
            {cancelLabel?.trim() ? cancelLabel : t("common.cancel")}
          </Button>
          {/* The cancel button and the destructive one are kept apart (docs/ui-ux/04, section 8.2, rule 4). */}
          <Button type="submit" form={formId} size="sm" variant="destructive" className="ml-6" disabled={!ready} loading={submitting}>
            {confirmLabel}
          </Button>
        </>
      }
    >
      <form id={formId} noValidate onSubmit={handleSubmit} className="flex flex-col gap-3">
        {hasError ? (
          <Alert ref={errorRef} variant="destructive">
            <p>{error}</p>
            {errorDetail === undefined || errorDetail.trim() === "" ? null : <p className="mt-1">{errorDetail}</p>}
          </Alert>
        ) : null}
        <Alert variant="warning">
          <p>{consequence}</p>
        </Alert>
        {children}
        <FormField label={t("destructiveConfirm.wordLabel", { word: confirmationWord })} description={t("destructiveConfirm.wordHelp")} required>
          {(control) => (
            <Input
              {...control}
              value={typed}
              readOnly={submitting}
              autoComplete="off"
              autoCapitalize="characters"
              spellCheck={false}
              onChange={(event) => {
                setTyped(event.target.value);
              }}
            />
          )}
        </FormField>
        <p aria-live="polite" aria-atomic="true" className="text-sm text-text-secondary">
          {statusMessage}
        </p>
      </form>
    </Dialog>
  );
}
