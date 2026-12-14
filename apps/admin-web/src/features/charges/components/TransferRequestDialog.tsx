import { Alert, MoneyAmount } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { OptionField, TextAreaField, TextField } from "../../../shared/resource-screen/components/fields.tsx";
import { ResourceFormDialog, type ResourceFormView } from "../../../shared/resource-screen/components/ResourceFormDialog.tsx";
import type { CreditSibling, CurrencyCredit } from "../charges-types.ts";
import { TRANSFER_CONTROL_IDS, TRANSFER_REASON_MAX, TRANSFER_REASON_MIN, transferReasonLength, type TransferField, type TransferValues } from "../credit-transfer-model.ts";

export interface TransferRequestDialogProps {
  /** The credit of the currency to give, as the server computed it for this moment. */
  readonly credit: CurrencyCredit;
  /** The siblings that owe something in that currency, as the server listed them. */
  readonly siblings: readonly CreditSibling[];
  readonly values: TransferValues;
  /** Already translated. */
  readonly fieldErrors: Readonly<Partial<Record<TransferField, string>>>;
  readonly form: ResourceFormView;
  readonly onChange: (field: TransferField, value: string) => void;
  readonly onBlur: (field: TransferField) => void;
  readonly onClose: () => void;
}

/**
 * The request to move part or all of the credit of a student to the open charges of a sibling: the sibling, the amount (above zero, typed as text) and the
 * reason. The credit and what the chosen sibling owes are the server's figures, shown through the money component; whether the amount reaches is the
 * server's to decide, so the browser compares and adds nothing. The request is born pending and another person decides it.
 */
export function TransferRequestDialog({ credit, siblings, values, fieldErrors, form, onChange, onBlur, onClose }: TransferRequestDialogProps) {
  const { t } = useAdminText();
  const bind = (field: TransferField) => ({
    controlId: TRANSFER_CONTROL_IDS[field],
    value: values[field],
    error: fieldErrors[field],
    onChange: (value: string) => {
      onChange(field, value);
    },
    onBlur: () => {
      onBlur(field);
    },
  });
  const owed = siblings.find((sibling) => sibling.studentId === values.sibling)?.debts.find((debt) => debt.currency === credit.currency)?.owed;
  const count = transferReasonLength(values.reason);

  return (
    <ResourceFormDialog
      title={t("charges.transfer.request.title")}
      description={t("charges.transfer.request.description")}
      submitLabel={t("charges.transfer.request.submit")}
      size="lg"
      form={form}
      onClose={onClose}
    >
      <dl className="grid grid-cols-[auto_1fr] items-baseline gap-x-4 gap-y-1 text-sm">
        <dt className="text-text-secondary">{t("charges.transfer.request.available")}</dt>
        <dd className="text-right">
          <MoneyAmount value={credit.available} size="sm" emphasis="strong" />
        </dd>
        {owed === undefined ? null : (
          <>
            <dt className="text-text-secondary">{t("charges.transfer.request.siblingOwes")}</dt>
            <dd className="text-right">
              <MoneyAmount value={owed} size="sm" emphasis="strong" />
            </dd>
          </>
        )}
      </dl>
      <OptionField
        label={t("charges.transfer.request.fields.sibling")}
        required
        placeholder={t("charges.transfer.request.siblingPlaceholder")}
        options={siblings.map((sibling) => ({
          value: sibling.studentId,
          label: t("charges.transfer.request.siblingOption", { name: `${sibling.firstName} ${sibling.lastName}`, code: sibling.studentCode }),
        }))}
        {...bind("sibling")}
      />
      <TextField label={t("charges.transfer.request.fields.amount")} required kind="numeric" description={t("charges.transfer.request.help.amount")} {...bind("amount")} />
      <TextAreaField
        label={t("charges.transfer.request.fields.reason")}
        required
        rows={4}
        maxLength={TRANSFER_REASON_MAX}
        description={t("charges.transfer.request.help.reason", { min: TRANSFER_REASON_MIN, max: TRANSFER_REASON_MAX })}
        {...bind("reason")}
      />
      <p className="text-right text-xs text-text-secondary tabular-nums">{t("charges.transfer.request.counter", { count, max: TRANSFER_REASON_MAX })}</p>
      <Alert variant="warning">
        <p>{t("charges.transfer.request.consequence")}</p>
      </Alert>
    </ResourceFormDialog>
  );
}
