import { useNavigate } from "@tanstack/react-router";
import { useAdminText } from "../../i18n/use-admin-text.ts";
import { ApiFailure } from "../../shared/api/api-failure.ts";
import { invoicePath } from "../../shared/navigation/invoice-paths.ts";
import { PAYMENTS_PATH, paymentPath } from "../../shared/navigation/payment-paths.ts";
import type { ResourceNotice } from "../../shared/resource-screen/components/ResourceScreen.tsx";
import { loadFailureOf } from "../../shared/resource-screen/resource-failure.ts";
import { CreditNoteDetailView, type CreditNoteDetailState } from "./components/CreditNoteDetailView.tsx";
import { useCreditNoteDetail } from "./use-credit-note-queries.ts";

export interface CreditNoteDetailContainerProps {
  readonly creditNoteId: string;
  /** The person arrives from the issuance of this note: the page says that it was just issued. */
  readonly issued?: boolean;
}

/**
 * One credit note, read only. A note is never edited or deleted, so the screen offers no write: it shows what the server holds, as it holds it, and links to the
 * invoice it corrects and to the payment it comes from. A person who arrives from the issuance is told that the note was just issued. The server decides who reads
 * which note (the same reach as the invoice) and answers 404 for one that is not in reach.
 */
export function CreditNoteDetailContainer({ creditNoteId, issued = false }: CreditNoteDetailContainerProps) {
  const { t } = useAdminText();
  const navigate = useNavigate();
  const detail = useCreditNoteDetail(creditNoteId);

  function stateOf(): CreditNoteDetailState {
    if (detail.data !== undefined) return { kind: "ready", note: detail.data };
    if (detail.isError) {
      const status = detail.error instanceof ApiFailure && detail.error.result.kind === "problem" ? detail.error.result.problem.status : undefined;
      if (status === 404) return { kind: "blocked", title: t("invoicing.creditNotes.detail.notFoundTitle"), description: t("invoicing.creditNotes.detail.notFoundDescription") };
      if (status === 403) return { kind: "blocked", title: t("invoicing.creditNotes.detail.forbiddenTitle"), description: t("invoicing.creditNotes.detail.forbiddenDescription") };
      const failure = loadFailureOf(detail.error);
      return {
        kind: "error",
        title: t("invoicing.creditNotes.detail.loadFailed"),
        description: [t(failure.key), failure.traceId === undefined ? "" : t("resource.trace", { traceId: failure.traceId })].filter((part) => part !== "").join(" "),
        onRetry: () => void detail.refetch(),
      };
    }
    return { kind: "loading" };
  }

  const state = stateOf();
  const notice: ResourceNotice | undefined =
    issued && state.kind === "ready" ? { tone: "success", message: t("invoicing.creditNotes.detail.issuedNotice", { number: state.note.number }) } : undefined;

  return (
    <CreditNoteDetailView
      state={state}
      notice={notice}
      backHref={PAYMENTS_PATH}
      onBack={() => void navigate({ to: PAYMENTS_PATH })}
      invoiceHrefOf={invoicePath}
      onViewInvoice={(invoiceId) => void navigate({ to: invoicePath(invoiceId) })}
      onViewPayment={(paymentId) => void navigate({ to: paymentPath(paymentId) })}
    />
  );
}
