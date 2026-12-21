import { Card } from "@confia/ui";
import { useId } from "react";
import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { OptionField, TextField } from "../../../shared/resource-screen/components/fields.tsx";
import { ResourceFormActions, ResourceFormBody, type ResourceFormView } from "../../../shared/resource-screen/components/ResourceFormBody.tsx";
import { CAI_DOCUMENT_TYPES, CAI_RANGE_CONTROL_IDS, type CaiRangeField, type CaiRangeValues } from "../cai-range-form.ts";

export interface CaiRangeFormProps {
  readonly values: CaiRangeValues;
  /** Already translated. */
  readonly fieldErrors: Readonly<Partial<Record<CaiRangeField, string>>>;
  readonly form: ResourceFormView;
  readonly onChange: (field: CaiRangeField, value: string) => void;
  readonly onBlur: (field: CaiRangeField) => void;
  /** Cancelar: the person leaves without registering. */
  readonly onClose: () => void;
}

/**
 * The registration of a CAI range: what the SAR authorized, as it appears in the authorization. The range is born pending and what is
 * registered is never edited, so the page says both (in its heading). The formats are provisional until the accountant validates them, and the form says that too.
 * Each field keeps its short rule visible and explains itself behind an information button (docs/ui-ux/02: a note is never the only carrier of what a field needs).
 * The fields lie in two columns from the medium width, in the order a person reads the authorization; the form body is the one of the dialogs.
 */
export function CaiRangeForm({ values, fieldErrors, form, onChange, onBlur, onClose }: CaiRangeFormProps) {
  const { t } = useAdminText();
  const formId = useId();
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

  const help = (field: CaiRangeField, rule: "cai" | "code" | "rangeFrom" | "rangeTo" | "authorizedOn" | "issuanceDeadline" | "documentType") => ({
    description: t(`invoicing.caiRanges.form.help.${rule}`),
    info: t(`invoicing.caiRanges.form.info.${field}`),
  });

  return (
    <Card padding="md">
      <ResourceFormBody formId={formId} form={form}>
        <p className="text-sm text-text-secondary">{t("invoicing.caiRanges.form.provisional")}</p>
        <div className="grid grid-cols-1 gap-x-4 gap-y-3 md:grid-cols-2">
          <TextField label={t("invoicing.caiRanges.form.fields.cai")} required {...help("cai", "cai")} {...text("cai")} />
          <OptionField
            label={t("invoicing.caiRanges.form.fields.documentType")}
            required
            controlId={CAI_RANGE_CONTROL_IDS.documentType}
            value={values.documentType}
            options={CAI_DOCUMENT_TYPES.map((type) => ({ value: type, label: t(`invoicing.caiRanges.documentTypes.${type}`) }))}
            {...help("documentType", "documentType")}
            onChange={(value) => {
              onChange("documentType", value);
            }}
            onBlur={() => {
              onBlur("documentType");
            }}
          />
          <TextField label={t("invoicing.caiRanges.form.fields.establishmentCode")} required {...help("establishmentCode", "code")} {...text("establishmentCode")} />
          <TextField label={t("invoicing.caiRanges.form.fields.emissionPointCode")} required {...help("emissionPointCode", "code")} {...text("emissionPointCode")} />
          <TextField label={t("invoicing.caiRanges.form.fields.rangeFrom")} required kind="numeric" {...help("rangeFrom", "rangeFrom")} {...text("rangeFrom")} />
          <TextField label={t("invoicing.caiRanges.form.fields.rangeTo")} required kind="numeric" {...help("rangeTo", "rangeTo")} {...text("rangeTo")} />
          <TextField label={t("invoicing.caiRanges.form.fields.authorizedOn")} required kind="date" {...help("authorizedOn", "authorizedOn")} {...text("authorizedOn")} />
          <TextField label={t("invoicing.caiRanges.form.fields.issuanceDeadline")} required kind="date" {...help("issuanceDeadline", "issuanceDeadline")} {...text("issuanceDeadline")} />
        </div>
      </ResourceFormBody>
      <div className="mt-4 flex justify-end gap-2">
        <ResourceFormActions formId={formId} submitLabel={t("invoicing.caiRanges.form.submit")} submitting={form.submitting} onClose={onClose} />
      </div>
    </Card>
  );
}
