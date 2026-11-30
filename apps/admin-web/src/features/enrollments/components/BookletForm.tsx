import { useAdminText } from "../../../i18n/use-admin-text.ts";
import { TextField } from "../../../shared/resource-screen/components/fields.tsx";
import { ResourceFormDialog, type ResourceFormView } from "../../../shared/resource-screen/components/ResourceFormDialog.tsx";
import { BOOKLET_CONTROL_IDS, type BookletField, type BookletValues } from "../enrollment-forms.ts";

export interface BookletFormProps {
  /** Already translated: the student the enrollment is of. */
  readonly studentName: string;
  readonly values: BookletValues;
  /** Already translated. */
  readonly fieldErrors: Readonly<Partial<Record<BookletField, string>>>;
  readonly form: ResourceFormView;
  readonly onChange: (field: BookletField, value: string) => void;
  readonly onBlur: (field: BookletField) => void;
  readonly onClose: () => void;
}

/**
 * The form to set, change or remove the booklet number of an enrollment, in a dialog. The number is informational; an empty
 * field removes it, and the help under the field says so.
 */
export function BookletForm({ studentName, values, fieldErrors, form, onChange, onBlur, onClose }: BookletFormProps) {
  const { t } = useAdminText();
  return (
    <ResourceFormDialog
      title={t("enrollments.booklet.title")}
      description={t("enrollments.booklet.description", { name: studentName })}
      submitLabel={t("enrollments.booklet.submit")}
      form={form}
      onClose={onClose}
    >
      <TextField
        label={t("enrollments.booklet.label")}
        controlId={BOOKLET_CONTROL_IDS.bookletNumber}
        description={t("enrollments.booklet.help")}
        value={values.bookletNumber}
        error={fieldErrors.bookletNumber}
        onChange={(value) => {
          onChange("bookletNumber", value);
        }}
        onBlur={() => {
          onBlur("bookletNumber");
        }}
      />
    </ResourceFormDialog>
  );
}
