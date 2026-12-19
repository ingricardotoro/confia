import { useAdminText } from "../../../i18n/use-admin-text.ts";
import type { CaiRange } from "../../../shared/api/invoicing-operations.ts";
import { formatIsoDate } from "../../../shared/format/format-date.ts";
import { TextAreaField } from "../../../shared/resource-screen/components/fields.tsx";
import { ResourceFormDialog, type ResourceFormView } from "../../../shared/resource-screen/components/ResourceFormDialog.tsx";
import { SUSPENSION_REASON_MAX } from "../cai-range-model.ts";
import { formatCount } from "../format-count.ts";

export const SUSPENSION_REASON_ID = "cai-range-suspension-reason";

/** What the person is deciding, restated from the range as the server holds it, so the decision is never blind. */
function Restatement({ range }: { readonly range: CaiRange }) {
  const { t } = useAdminText();
  return (
    <dl className="grid grid-cols-[auto_1fr] gap-x-4 gap-y-1 text-sm">
      <dt className="text-text-secondary">{t("invoicing.caiRanges.detail.fields.cai")}</dt>
      <dd className="font-identifier">{range.cai}</dd>
      <dt className="text-text-secondary">{t("invoicing.caiRanges.detail.fields.documentType")}</dt>
      <dd>{t(`invoicing.caiRanges.documentTypes.${range.documentType}`)}</dd>
      <dt className="text-text-secondary">{t("invoicing.caiRanges.detail.fields.establishment")}</dt>
      <dd className="font-identifier">{range.establishmentCode}</dd>
      <dt className="text-text-secondary">{t("invoicing.caiRanges.detail.fields.emissionPoint")}</dt>
      <dd className="font-identifier">{range.emissionPointCode}</dd>
      <dt className="text-text-secondary">{t("invoicing.caiRanges.detail.fields.range")}</dt>
      <dd className="tabular-nums">{t("invoicing.caiRanges.rangeValue", { from: formatCount(range.rangeFrom), to: formatCount(range.rangeTo) })}</dd>
      <dt className="text-text-secondary">{t("invoicing.caiRanges.detail.fields.issuanceDeadline")}</dt>
      <dd>{formatIsoDate(range.issuanceDeadline)}</dd>
    </dl>
  );
}

export interface ActivateCaiRangeDialogProps {
  readonly range: CaiRange;
  readonly form: ResourceFormView;
  readonly onClose: () => void;
}

/** The explicit activation of a pending range: it restates the range and says what activating means, and who cannot do it. */
export function ActivateCaiRangeDialog({ range, form, onClose }: ActivateCaiRangeDialogProps) {
  const { t } = useAdminText();
  return (
    <ResourceFormDialog
      title={t("invoicing.caiRanges.activate.title")}
      description={t("invoicing.caiRanges.activate.description")}
      submitLabel={t("invoicing.caiRanges.activate.submit")}
      submitVariant="success"
      form={form}
      onClose={onClose}
    >
      <Restatement range={range} />
    </ResourceFormDialog>
  );
}

export interface SuspendCaiRangeDialogProps {
  readonly range: CaiRange;
  readonly reason: string;
  /** Already translated. */
  readonly reasonError?: string | undefined;
  readonly form: ResourceFormView;
  readonly onReasonChange: (reason: string) => void;
  readonly onReasonBlur: () => void;
  readonly onClose: () => void;
}

/** The explicit suspension of a pending or active range: it restates the range, says that it cannot be reactivated, and asks for the reason (required, up to 500 characters). */
export function SuspendCaiRangeDialog({ range, reason, reasonError, form, onReasonChange, onReasonBlur, onClose }: SuspendCaiRangeDialogProps) {
  const { t } = useAdminText();
  return (
    <ResourceFormDialog
      title={t("invoicing.caiRanges.suspend.title")}
      description={t("invoicing.caiRanges.suspend.description")}
      submitLabel={t("invoicing.caiRanges.suspend.submit")}
      submitVariant="destructive"
      form={form}
      onClose={onClose}
    >
      <Restatement range={range} />
      <TextAreaField
        label={t("invoicing.caiRanges.suspend.reason")}
        controlId={SUSPENSION_REASON_ID}
        required
        maxLength={SUSPENSION_REASON_MAX}
        description={t("invoicing.caiRanges.suspend.reasonHelp")}
        value={reason}
        error={reasonError}
        onChange={onReasonChange}
        onBlur={onReasonBlur}
      />
    </ResourceFormDialog>
  );
}
