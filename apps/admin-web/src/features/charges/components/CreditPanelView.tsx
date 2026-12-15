import { Alert, Button, Card, EmptyState, ErrorState, KeyFigure, MoneyAmount, Skeleton } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import type { CurrencyCredit } from "../charges-types.ts";
import { currencyNameOf } from "../statement-model.ts";

export type CreditPanelState =
  | { readonly kind: "loading" }
  | { readonly kind: "error"; readonly title: string; readonly description: string; readonly onRetry: () => void }
  /** The student has no credit in any currency (the server lists only the currencies that have some). */
  | { readonly kind: "empty" }
  | { readonly kind: "ready"; readonly credits: readonly CurrencyCredit[] };

export interface CreditPanelViewProps {
  readonly state: CreditPanelState;
  /** Whether the person holds `payments:create`. Without it the action is not drawn (the server decides again). */
  readonly canApply: boolean;
  /** The success of the last application, already translated. It is told in a live region. */
  readonly notice?: string | undefined;
  readonly onApply: (currency: string) => void;
  /**
   * Whether the interface offers the transfer of the credit of this currency to a sibling: the person holds `payments:void` and the server says some sibling owes
   * in that currency. Absent: never offered. The server decides again.
   */
  readonly canTransfer?: ((currency: string) => boolean) | undefined;
  readonly onTransfer?: ((currency: string) => void) | undefined;
  /**
   * The failed read of the siblings, already translated: without it the interface cannot know whether a transfer is possible, so it says so with a retry
   * instead of silently drawing no action. Absent: the siblings were read, or the person may not transfer.
   */
  readonly siblingsFailure?: { readonly description: string; readonly onRetry: () => void } | undefined;
  /** Whether the interface offers to refund the credit of this currency to a guardian: the person holds `payments:void`. Absent: never offered. The server decides again. */
  readonly canRefund?: ((currency: string) => boolean) | undefined;
  readonly onRefund?: ((currency: string) => void) | undefined;
  /** Reads the credit again: the way forward of a student who has none. */
  readonly onRefresh: () => void;
}

/**
 * The credit of a student on the statement: for each currency the credit the confirmed payments left, how much the open charges can receive now and what would
 * stay in favor, and the action to apply it for a person who may. It renders what it is given: every figure is the server's, shown through the money
 * component and never added, subtracted or rounded, and whether there is anything to apply is the server's preview, not a judgement of the browser.
 */
export function CreditPanelView({ state, canApply, notice, onApply, canTransfer, onTransfer, siblingsFailure, canRefund, onRefund, onRefresh }: CreditPanelViewProps) {
  const { t } = useAdminText();
  return (
    <section aria-labelledby="student-credit-heading" className="flex flex-col gap-3">
      <div>
        <h3 id="student-credit-heading" className="text-lg font-semibold">
          {t("charges.credit.heading")}
        </h3>
        <p className="text-sm text-text-secondary">{t("charges.credit.description")}</p>
      </div>
      <div role="status" aria-live="polite">
        {notice === undefined ? null : <Alert variant="info">{notice}</Alert>}
      </div>
      {state.kind !== "ready" || siblingsFailure === undefined ? null : (
        <Alert variant="warning" title={t("charges.transfer.siblingsFailed")}>
          <div className="flex flex-col items-start gap-2">
            <p>{siblingsFailure.description}</p>
            <Button variant="secondary" size="sm" onClick={siblingsFailure.onRetry}>
              {t("charges.transfer.siblingsRetry")}
            </Button>
          </div>
        </Alert>
      )}
      {state.kind === "loading" ? (
        <div aria-busy="true" className="flex flex-col gap-2">
          <p role="status" className="sr-only">
            {t("charges.credit.loading")}
          </p>
          <Skeleton className="h-24 w-full" />
        </div>
      ) : state.kind === "error" ? (
        <ErrorState title={state.title} description={state.description} onRetry={state.onRetry} />
      ) : state.kind === "empty" ? (
        <EmptyState
          title={t("charges.credit.emptyTitle")} description={t("charges.credit.emptyDescription")}
          action={{ label: t("charges.credit.refresh"), onAction: onRefresh }}
        />
      ) : (
        state.credits.map((credit) => (
          <Card key={credit.currency} padding="sm" title={t("charges.credit.sectionTitle", { currency: currencyNameOf(credit.currency), code: credit.currency })}>
            <div className="flex flex-col gap-3">
              <div className="grid grid-cols-1 gap-2 sm:grid-cols-3">
                <KeyFigure label={t("charges.credit.available")} value={<MoneyAmount value={credit.available} size="xl" emphasis="strong" />} />
                <KeyFigure label={t("charges.credit.applicable")} value={<MoneyAmount value={credit.applicable} size="xl" />} />
                <KeyFigure label={t("charges.credit.remaining")} value={<MoneyAmount value={credit.remaining} size="xl" />} />
              </div>
              {credit.preview.length === 0 ? <p className="text-sm text-text-secondary">{t("charges.credit.noOpenCharges")}</p> : null}
              {(credit.preview.length > 0 && canApply) || canTransfer?.(credit.currency) === true || canRefund?.(credit.currency) === true ? (
                <div className="flex flex-wrap gap-2">
                  {credit.preview.length > 0 && canApply ? (
                    <Button
                      size="sm"
                      aria-label={t("charges.credit.applyIn", { currency: currencyNameOf(credit.currency) })}
                      onClick={() => {
                        onApply(credit.currency);
                      }}
                    >
                      {t("charges.credit.apply")}
                    </Button>
                  ) : null}
                  {canTransfer?.(credit.currency) === true ? (
                    <Button
                      size="sm"
                      variant="secondary"
                      aria-label={t("charges.transfer.buttonIn", { currency: currencyNameOf(credit.currency) })}
                      onClick={() => {
                        onTransfer?.(credit.currency);
                      }}
                    >
                      {t("charges.transfer.button")}
                    </Button>
                  ) : null}
                  {canRefund?.(credit.currency) === true ? (
                    <Button
                      size="sm"
                      variant="secondary"
                      aria-label={t("charges.refund.buttonIn", { currency: currencyNameOf(credit.currency) })}
                      onClick={() => {
                        onRefund?.(credit.currency);
                      }}
                    >
                      {t("charges.refund.button")}
                    </Button>
                  ) : null}
                </div>
              ) : null}
            </div>
          </Card>
        ))
      )}
    </section>
  );
}
