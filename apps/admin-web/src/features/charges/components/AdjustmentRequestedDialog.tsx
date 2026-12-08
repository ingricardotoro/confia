import { Button, Dialog, MoneyAmount } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { formatInstant } from "../../../shared/format/format-date.ts";
import type { Adjustment } from "../charges-types.ts";
import { AdjustmentStatusBadge } from "./AdjustmentStatusBadge.tsx";

export interface AdjustmentRequestedDialogProps {
  /** The request the server accepted. */
  readonly request: Adjustment;
  readonly onView: () => void;
  readonly onClose: () => void;
}

/**
 * What the server answered to a request: the pending request with its amount exactly as the server holds it (nothing here adds or rounds an amount), and
 * the way to open it. It says that what is owed on the charge did not change, because nobody approved yet.
 */
export function AdjustmentRequestedDialog({ request, onView, onClose }: AdjustmentRequestedDialogProps) {
  const { t } = useAdminText();
  const none = t("charges.adjustment.list.noValue");
  return (
    <Dialog
      open
      size="md"
      title={t("charges.adjustment.requested.title")}
      description={t("charges.adjustment.requested.description")}
      onOpenChange={(open) => {
        if (!open) onClose();
      }}
      footer={
        <>
          <Button variant="secondary" size="sm" onClick={onView}>
            {t("charges.adjustment.requested.view")}
          </Button>
          <Button size="sm" onClick={onClose}>
            {t("charges.adjustment.requested.close")}
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-3">
        <dl className="grid grid-cols-[auto_1fr] items-baseline gap-x-4 gap-y-1 text-sm">
          <dt className="text-text-secondary">{t("charges.adjustment.requested.concept")}</dt>
          <dd className="font-medium text-text-primary">{request.conceptName ?? request.conceptCode ?? none}</dd>
          <dt className="text-text-secondary">{t("charges.adjustment.requested.period")}</dt>
          <dd>{request.periodLabel ?? none}</dd>
          <dt className="text-text-secondary">{t("charges.adjustment.requested.amount")}</dt>
          <dd className="text-right">
            <MoneyAmount value={request.amount} emphasis="strong" />
          </dd>
          <dt className="text-text-secondary">{t("charges.adjustment.requested.expiresAt")}</dt>
          <dd>{formatInstant(request.expiresAt)}</dd>
          <dt className="text-text-secondary">{t("charges.adjustment.requested.status")}</dt>
          <dd>
            <AdjustmentStatusBadge status={request.status} />
          </dd>
        </dl>
        <p className="text-sm text-text-secondary">{t("charges.adjustment.requested.note")}</p>
      </div>
    </Dialog>
  );
}
