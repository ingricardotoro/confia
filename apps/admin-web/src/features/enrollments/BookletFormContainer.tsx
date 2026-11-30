import { useAccessForm } from "../../shared/forms/use-access-form.ts";
import { failureOf } from "../../shared/resource-screen/resource-failure.ts";
import { fieldSpecs } from "../../shared/resource-screen/resource-form.ts";
import { BookletForm } from "./components/BookletForm.tsx";
import { BOOKLET_CONTROL_IDS, bookletBodyOf, initialBookletValues, validateBooklet, type BookletField } from "./enrollment-forms.ts";
import { studentNameOf, type Enrollment } from "./enrollment-model.ts";
import type { EnrollmentWrite } from "./use-enrollments-queries.ts";

export interface BookletFormContainerProps {
  readonly row: Enrollment;
  /** Rejects with the failure of the request; resolves when the number is saved or removed. */
  readonly save: (write: Extract<EnrollmentWrite, { kind: "booklet" }>) => Promise<void>;
  readonly onClose: () => void;
}

/** The behavior of the booklet form: it starts on the current number, and validates, sends once and reports as the others do. */
export function BookletFormContainer({ row, save, onClose }: BookletFormContainerProps) {
  const form = useAccessForm<BookletField>({
    fields: fieldSpecs(BOOKLET_CONTROL_IDS, initialBookletValues(row.bookletNumber), ["bookletNumber"]),
    validate: validateBooklet,
    submit: async (values) => {
      try {
        await save({ kind: "booklet", id: row.id, body: bookletBodyOf(values) });
        return undefined;
      } catch (error) {
        return failureOf(error);
      }
    },
    waitingKey: "enrollments.booklet.saving",
  });

  return (
    <BookletForm
      studentName={studentNameOf(row)}
      values={form.values}
      fieldErrors={form.fieldErrors}
      form={form}
      onChange={form.onChange}
      onBlur={form.onBlur}
      onClose={onClose}
    />
  );
}
