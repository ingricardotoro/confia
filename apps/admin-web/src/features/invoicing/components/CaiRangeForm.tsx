import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { FieldGrid, FullRow, OptionField, TextField } from "../../../shared/resource-screen/components/fields.tsx";
import { ResourceFormDialog, type ResourceFormView } from "../../../shared/resource-screen/components/ResourceFormDialog.tsx";
import { CAI_DOCUMENT_TYPES, CAI_RANGE_CONTROL_IDS, type CaiRangeField, type CaiRangeValues } from "../cai-range-form.ts";

export interface CaiRangeFormProps {
  readonly values: CaiRangeValues;
  /** Already translated. */
  readonly fieldErrors: Readonly<Partial<Record<CaiRangeField, string>>>;
  readonly form: ResourceFormView;
  readonly onChange: (field: CaiRangeField, value: string) => void;
  readonly onBlur: (field: CaiRangeField) => void;
  readonly onClose: () => void;
}

/**
 * The registration of a CAI range: what the SAR authorized, as it appears in the authorization. The range is born pending and what is
 * registered is never edited, so the dialog says both. The formats are provisional until the accountant validates them, and the dialog says that too.
 */
export function CaiRangeForm({ values, fieldErrors, form, onChange, onBlur, onClose }: CaiRangeFormProps) {
  const { t } = useAdminText();
  const text = (field: CaiRangeField) => ({
    controlId: CAI_RANGE_CONTROL_IDS[field],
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
      title={t("invoicing.caiRanges.form.createTitle")}
      description={t("invoicing.caiRanges.form.createDescription")}
      submitLabel={t("invoicing.caiRanges.form.submit")}
      size="lg"
      form={form}
      onClose={onClose}
    >
      <p className="text-sm text-text-secondary">{t("invoicing.caiRanges.form.provisional")}</p>
      <FieldGrid>
        <FullRow>
          <TextField label={t("invoicing.caiRanges.form.fields.cai")} required description={t("invoicing.caiRanges.form.help.cai")} {...text("cai")} />
        </FullRow>
        <FullRow>
          <OptionField
            label={t("invoicing.caiRanges.form.fields.documentType")}
            required
            controlId={CAI_RANGE_CONTROL_IDS.documentType}
            value={values.documentType}
            options={CAI_DOCUMENT_TYPES.map((type) => ({ value: type, label: t(`invoicing.caiRanges.documentTypes.${type}`) }))}
            onChange={(value) => {
              onChange("documentType", value);
            }}
            onBlur={() => {
              onBlur("documentType");
            }}
          />
        </FullRow>
        <TextField label={t("invoicing.caiRanges.form.fields.establishmentCode")} required description={t("invoicing.caiRanges.form.help.code")} {...text("establishmentCode")} />
        <TextField label={t("invoicing.caiRanges.form.fields.emissionPointCode")} required description={t("invoicing.caiRanges.form.help.code")} {...text("emissionPointCode")} />
        <TextField label={t("invoicing.caiRanges.form.fields.rangeFrom")} required kind="numeric" description={t("invoicing.caiRanges.form.help.rangeFrom")} {...text("rangeFrom")} />
        <TextField label={t("invoicing.caiRanges.form.fields.rangeTo")} required kind="numeric" description={t("invoicing.caiRanges.form.help.rangeTo")} {...text("rangeTo")} />
        <TextField label={t("invoicing.caiRanges.form.fields.authorizedOn")} required kind="date" description={t("invoicing.caiRanges.form.help.authorizedOn")} {...text("authorizedOn")} />
        <TextField label={t("invoicing.caiRanges.form.fields.issuanceDeadline")} required kind="date" description={t("invoicing.caiRanges.form.help.issuanceDeadline")} {...text("issuanceDeadline")} />
      </FieldGrid>
    </ResourceFormDialog>
  );
}
