import { Alert } from "@confia/ui";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { TextField } from "../../../shared/resource-screen/components/fields.tsx";
import { ResourceFormDialog, type ResourceFormView } from "../../../shared/resource-screen/components/ResourceFormDialog.tsx";
import type { CreditRefund } from "../charges-types.ts";
import { DELIVERY_CONTROL_IDS, type DeliveryField, type DeliveryValues } from "../credit-refund-model.ts";
import { RefundRestatement } from "./RefundDecisionDialogs.tsx";

export interface DeliverRefundInCashDialogProps {
  readonly refund: CreditRefund;
  readonly form: ResourceFormView;
  readonly onClose: () => void;
}

/**
 * The delivery of a refund in cash: the cashier confirms that the money left their hands. The server uses their own open session (and says so when there is none),
 * writes the `refund_out` movement and the entry in the ledger, and nothing of it can be undone, so the consequence is in view and the confirmation is explicit.
 */
export function DeliverRefundInCashDialog({ refund, form, onClose }: DeliverRefundInCashDialogProps) {
  const { t } = useAdminText();
  return (
    <ResourceFormDialog
      title={t("charges.refund.deliverCash.title")}
      description={t("charges.refund.deliverCash.description")}
      submitLabel={t("charges.refund.deliverCash.submit")}
      submitVariant="success"
      form={form}
      onClose={onClose}
    >
      <RefundRestatement refund={refund} />
      <Alert variant="warning">
        <p>{t("charges.refund.deliverCash.consequence")}</p>
      </Alert>
    </ResourceFormDialog>
  );
}

export interface DeliverRefundByTransferDialogProps {
  readonly refund: CreditRefund;
  readonly values: DeliveryValues;
  /** Already translated. */
  readonly fieldErrors: Readonly<Partial<Record<DeliveryField, string>>>;
  readonly form: ResourceFormView;
  readonly onChange: (field: DeliveryField, value: string) => void;
  readonly onBlur: (field: DeliveryField) => void;
  readonly onClose: () => void;
}

/** The delivery of a refund by transfer: the bank and the reference of the transfer that was made. No account number is asked for or kept. */
export function DeliverRefundByTransferDialog({ refund, values, fieldErrors, form, onChange, onBlur, onClose }: DeliverRefundByTransferDialogProps) {
  const { t } = useAdminText();
  const bind = (field: DeliveryField) => ({
    controlId: DELIVERY_CONTROL_IDS[field],
    value: values[field],
    error: fieldErrors[field],
    onChange: (value: string) => {
      onChange(field, value);
    },
    onBlur: () => {
      onBlur(field);
    },
  });
  return (
    <ResourceFormDialog
      title={t("charges.refund.deliverTransfer.title")}
      description={t("charges.refund.deliverTransfer.description")}
      submitLabel={t("charges.refund.deliverTransfer.submit")}
      submitVariant="success"
      form={form}
      onClose={onClose}
    >
      <RefundRestatement refund={refund} />
      <TextField label={t("charges.refund.deliverTransfer.bankName")} required description={t("charges.refund.deliverTransfer.bankNameHelp")} {...bind("bankName")} />
      <TextField label={t("charges.refund.deliverTransfer.reference")} required description={t("charges.refund.deliverTransfer.referenceHelp")} {...bind("reference")} />
      <Alert variant="warning">
        <p>{t("charges.refund.deliverTransfer.consequence")}</p>
      </Alert>
    </ResourceFormDialog>
  );
}
