import type { TableSort } from "@confia/ui";
import { useEffect, useRef, useState } from "react";
import { useAdminText } from "../../i18n/use-admin-text.ts";
import { usePermissions } from "../../shared/permissions/permissions.tsx";
import { toApiParams } from "../../shared/resource-screen/list-search.ts";
import type { ResourceNotice } from "../../shared/resource-screen/components/ResourceScreen.tsx";
import type { SearchChange } from "../../shared/resource-screen/search-change.ts";
import { useListState } from "../../shared/resource-screen/use-list-state.ts";
import { optionsOf, useYearLookup } from "../../shared/organization-lookups/use-lookups.ts";
import { EnrollmentsView } from "./components/EnrollmentsView.tsx";
import { BookletFormContainer } from "./BookletFormContainer.tsx";
import { EnrollFormContainer } from "./EnrollFormContainer.tsx";
import { EnrollmentDetailContainer } from "./EnrollmentDetailContainer.tsx";
import { detailButtonId, studentNameOf, type Enrollment } from "./enrollment-model.ts";
import type { EnrollmentsSearch } from "./enrollments-search.ts";
import { ExitFormContainer } from "./ExitFormContainer.tsx";
import { TransferFormContainer } from "./TransferFormContainer.tsx";
import { useEnrollmentList, useEnrollmentWrite, useYearSections } from "./use-enrollments-queries.ts";
import { useGradeLabels } from "./use-section-groups.ts";

export interface EnrollmentsContainerProps {
  readonly search: EnrollmentsSearch;
  readonly onSearchChange: SearchChange<EnrollmentsSearch>;
}

type DialogState =
  | { readonly kind: "closed" }
  | { readonly kind: "enroll" }
  | { readonly kind: "detail" | "transfer" | "exit" | "booklet"; readonly row: Enrollment };

/** The order the server applies when the address names none: by last name, ascending. */
const DEFAULT_SORT: TableSort = { columnId: "studentLastName", direction: "asc" };

/**
 * The enrollments: the list as the server serves it (filtered, ordered and paged there), the dialogs to enroll, to see the
 * detail, to move to another section and to register an exit, and the notice of the last result. The state of the table
 * is the address's. With no year in the address the server lists the year in progress, and so does the year filter show it.
 */
export function EnrollmentsContainer({ search, onSearchChange }: EnrollmentsContainerProps) {
  const { can } = usePermissions();
  const { t } = useAdminText();
  const years = useYearLookup();
  const grades = useGradeLabels();
  const activeYear = years.rows.find((year) => year.status === "ACTIVE");
  const shownYearId = search.academicYearId ?? activeYear?.id;
  const sections = useYearSections(shownYearId, !years.loading);
  const list = useEnrollmentList(toApiParams(search));
  const write = useEnrollmentWrite();
  const [dialog, setDialog] = useState<DialogState>({ kind: "closed" });
  const [notice, setNotice] = useState<ResourceNotice>();
  // After an exit the row has no more actions to hold the focus: it goes to the detail of that row once the list shows it.
  const refocusId = useRef<string>(undefined);

  useEffect(() => {
    const id = refocusId.current;
    if (id === undefined || dialog.kind !== "closed") return;
    if (list.data?.items.find((row) => row.id === id)?.status === "ACTIVE") return;
    const target = document.getElementById(detailButtonId(id));
    if (target === null) return;
    target.focus();
    refocusId.current = undefined;
  }, [dialog, list.data]);

  const open = (next: DialogState) => {
    setNotice(undefined);
    setDialog(next);
  };
  const close = () => {
    setDialog({ kind: "closed" });
  };
  const done = (message: string) => {
    setDialog({ kind: "closed" });
    setNotice({ tone: "success", message });
  };

  const state = useListState({
    list,
    search,
    onSearchChange,
    filtered: search.gradeId !== undefined || search.sectionId !== undefined || search.status !== undefined || search.academicYearId !== undefined,
    cleared: { page: 1, pageSize: search.pageSize, sort: search.sort, academicYearId: undefined, gradeId: undefined, sectionId: undefined, status: undefined },
    onCreate: can("students:create")
      ? () => {
          open({ kind: "enroll" });
        }
      : undefined,
    loadFailedKey: "enrollments.loadFailed",
    emptyKeys: { title: "enrollments.emptyTitle", description: "enrollments.emptyDescription", action: "enrollments.emptyAction" },
    defaultSort: DEFAULT_SORT,
  });
  const lookupsFailed = years.failed || grades.failed || sections.isError;

  return (
    <>
      <EnrollmentsView
        rows={state.rows}
        table={state.table}
        pagination={state.pagination}
        notice={notice}
        filters={{
          year: {
            value: shownYearId ?? "",
            options: optionsOf(years.rows),
            withAll: activeYear === undefined,
            // Another year has other sections, so the section filter does not outlive the change.
            onChange: (id) => {
              onSearchChange({ ...search, academicYearId: id === "" ? undefined : id, sectionId: undefined, page: 1 }, { replace: true });
            },
          },
          grade: {
            value: search.gradeId ?? "",
            options: grades.options,
            onChange: (id) => {
              onSearchChange({ ...search, gradeId: id === "" ? undefined : id, page: 1 }, { replace: true });
            },
          },
          section: {
            value: search.sectionId ?? "",
            // The same section name exists in several grades, so each option says its grade.
            options: (sections.data?.items ?? []).map((item) => ({
              value: item.id,
              label: `${grades.labels.get(item.gradeId) ?? t("resource.unknownReference")} · ${item.name}`,
            })),
            onChange: (id) => {
              onSearchChange({ ...search, sectionId: id === "" ? undefined : id, page: 1 }, { replace: true });
            },
          },
          status: {
            value: search.status ?? "",
            onChange: (status) => {
              onSearchChange({ ...search, status: status === "" ? undefined : status, page: 1 }, { replace: true });
            },
          },
        }}
        lookupFailure={
          lookupsFailed
            ? {
                onRetry: () => {
                  if (years.failed) years.retry();
                  if (grades.failed) grades.retry();
                  if (sections.isError) void sections.refetch();
                },
              }
            : undefined
        }
        onCreate={
          can("students:create")
            ? () => {
                open({ kind: "enroll" });
              }
            : undefined
        }
        onDetail={(row) => {
          open({ kind: "detail", row });
        }}
        onTransfer={
          can("students:update")
            ? (row) => {
                open({ kind: "transfer", row });
              }
            : undefined
        }
        onExit={
          can("students:update")
            ? (row) => {
                open({ kind: "exit", row });
              }
            : undefined
        }
      />
      {dialog.kind === "enroll" ? (
        <EnrollFormContainer
          yearId={activeYear?.id}
          yearLoading={years.loading}
          gradeLabels={grades.labels}
          save={async (request) => {
            const saved = await write(request);
            done(t("enrollments.enroll.done", { name: studentNameOf(saved) }));
          }}
          onClose={close}
        />
      ) : null}
      {/* The booklet dialog opens over the detail, which stays under it: closing the dialog returns the focus to the action that opened it. */}
      {dialog.kind === "detail" || dialog.kind === "booklet" ? (
        <EnrollmentDetailContainer
          enrollmentId={dialog.row.id}
          onChangeBooklet={
            can("students:update")
              ? (row) => {
                  setDialog({ kind: "booklet", row });
                }
              : undefined
          }
          onClose={close}
        />
      ) : null}
      {dialog.kind === "booklet" ? (
        <BookletFormContainer
          key={dialog.row.id}
          row={dialog.row}
          save={async (request) => {
            const saved = await write(request);
            setDialog({ kind: "detail", row: saved });
            setNotice({
              tone: "success",
              message: t(saved.bookletNumber == null ? "enrollments.booklet.removed" : "enrollments.booklet.done", { name: studentNameOf(saved) }),
            });
          }}
          onClose={() => {
            setDialog({ kind: "detail", row: dialog.row });
          }}
        />
      ) : null}
      {dialog.kind === "transfer" ? (
        <TransferFormContainer
          key={dialog.row.id}
          row={dialog.row}
          gradeLabels={grades.labels}
          save={async (request) => {
            const saved = await write(request);
            done(t("enrollments.transfer.done", { name: studentNameOf(saved), section: saved.sectionName }));
          }}
          onClose={close}
        />
      ) : null}
      {dialog.kind === "exit" ? (
        <ExitFormContainer
          key={dialog.row.id}
          row={dialog.row}
          save={async (request) => {
            const saved = await write(request);
            refocusId.current = saved.id;
            done(t("enrollments.exit.done", { name: studentNameOf(saved) }));
          }}
          onClose={close}
        />
      ) : null}
    </>
  );
}
