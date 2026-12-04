import { Button, Dialog, MoneyAmount } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { formatInstant, formatIsoDate } from "../../../shared/format/format-date.ts";
import type { ManualCharge } from "../charges-types.ts";
import { ManualChargeStatusBadge } from "./ManualChargeStatusBadge.tsx";

export interface ManualChargeRequestedDialogProps {
  /** The request the server accepted, with the tax and the total it computed. */
  readonly request: ManualCharge;
  readonly onView: () => void;
  readonly onClose: () => void;
}

/**
 * What the server answered to a request: the pending request with its base, its tax and its total exactly as the server computed and rounded them
 * (nothing here adds or rounds an amount), and the way to open it. It says the account of the student did not change, because nobody approved yet.
 */
export function ManualChargeRequestedDialog({ request, onView, onClose }: ManualChargeRequestedDialogProps) {
  const { t } = useAdminText();
  const concept = request.conceptName ?? request.conceptCode ?? t("charges.manualCharge.list.noValue");
  return (
    <Dialog
      open
      size="md"
      title={t("charges.manualCharge.requested.title")}
      description={t("charges.manualCharge.requested.description")}
      onOpenChange={(open) => {
        if (!open) onClose();
      }}
      footer={
        <>
          <Button variant="secondary" size="sm" onClick={onView}>
            {t("charges.manualCharge.requested.view")}
          </Button>
          <Button size="sm" onClick={onClose}>
            {t("charges.manualCharge.requested.close")}
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-3">
        <dl className="grid grid-cols-[auto_1fr] items-baseline gap-x-4 gap-y-1 text-sm">
          <dt className="text-text-secondary">{t("charges.manualCharge.requested.concept")}</dt>
          <dd className="font-medium text-text-primary">{concept}</dd>
          <dt className="text-text-secondary">{t("charges.manualCharge.requested.period")}</dt>
          <dd>{request.periodLabel}</dd>
          <dt className="text-text-secondary">{t("charges.manualCharge.requested.dueOn")}</dt>
          <dd>{formatIsoDate(request.dueOn)}</dd>
          <dt className="text-text-secondary">{t("charges.manualCharge.requested.base")}</dt>
          <dd className="text-right">
            <MoneyAmount value={request.base} />
          </dd>
          <dt className="text-text-secondary">{t("charges.manualCharge.requested.tax")}</dt>
          <dd className="text-right">
            <MoneyAmount value={request.tax} />
          </dd>
          <dt className="text-text-secondary">{t("charges.manualCharge.requested.total")}</dt>
          <dd className="text-right">
            <MoneyAmount value={request.total} emphasis="strong" />
          </dd>
          <dt className="text-text-secondary">{t("charges.manualCharge.requested.expiresAt")}</dt>
          <dd>{formatInstant(request.expiresAt)}</dd>
          <dt className="text-text-secondary">{t("charges.manualCharge.requested.status")}</dt>
          <dd>
            <ManualChargeStatusBadge status={request.status} />
          </dd>
        </dl>
        <p className="text-sm text-text-secondary">{t("charges.manualCharge.requested.note")}</p>
      </div>
    </Dialog>
  );
}
