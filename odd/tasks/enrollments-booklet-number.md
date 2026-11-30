# Feature: enrollments-booklet-number (informational booklet number on the enrollment)

Objective: record the number of the paper payment booklet each enrolled student receives, per enrollment (school year).
Branch: `feat/enrollments-booklet-number`. Delivery: stacked-to-main, backend PR then frontend PR. Runners: Maven (JDK 25, targeted tests), Vitest, Playwright.

## Specs

- S1: The cut note `docs/cortes/enrollments-booklet-number.md` is the specification: every rule, endpoint, screen, edge case and acceptance criterion in it.
- S2: Owner request, verbatim: "a cada estudiante matriculado le otorgan un talonario , para que ellos tengan un comprobante de pago, al realizar un pago por cualquier via ellos pueden llevarlos a la admisnitracion para que se los llene luego de validar algun pago, ya sea en efectivo ahi en la caja, o transferencia, ellos desean que el sistema pueda registrar el numero de talonario que tiene el estudiante. este es solo un campo informativo"
- S3: Placement, user decision verbatim: "en la matricula".
- S4 (assumption, recorded in the cut note): optional, 1-30 chars, `^[A-Za-z0-9][A-Za-z0-9 /-]{0,29}$` after strip; editable in any status and in a closed year; not unique; not in the CSV import.

## Tasks

- T1 [S1-S4] inline: backend — V43 column + CHECK, domain, use cases (enroll with number, change number), jOOQ adapter, web (POST field, PUT /enrollments/{id}/booklet-number), permission, audit, tests, OpenAPI snapshot. Status: done (this commit); EnrollmentTest 36, ManageEnrollmentsTest 37, EnrollmentEndpointsIT 36, StudentsEnrollmentSchemaIT 9, CurrentSessionEndpointIT 17, ImportEnrollmentsEndpointsIT 21, OpenApiContractSnapshotTest 28 green. Tests written alongside, RED not observed separately.
- T2 [S1] delegated (context backstop, confia-frontend-dev): frontend — enroll form field, detail display and «Cambiar talonario» dialog gated on students:update, i18n, test doubles, tests, e2e journey. Status: done (second commit); typecheck and lint clean, admin-web unit suite 319 files / 3768 tests green, enrollments-crud.e2e.ts 5/5 green. Parent fixed e2e/mock-api/server.ts to read PUT bodies for enrollments.

## Log

- L1 (2026-11-30): "si, sigamos con los cargos manuales y ajustes de F3, se me ha solicitado agregar algo al sistema, a cada estudiante matriculado le otorgan un talonario , para que ellos tengan un comprobante de pago, al realizar un pago por cualquier via ellos pueden llevarlos a la admisnitracion para que se los llene luego de validar algun pago, ya sea en efectivo ahi en la caja, o transferencia, ellos desean que el sistema pueda registrar el numero de talonario que tiene el estudiante. este es solo un campo informativo"
- L2 (2026-11-30): placement decided: "en la matricula". Built before F3 deliverables 8 and 10. Mapping: enrollments have no edit route today (only create, transfer, exit), so changing the number needs a new route, use case, audit action and permission entry; table `students_enrollment` (V20), no triggers; latest migration V42.
- L3 (2026-11-30): T1 backend built. Risk: item 1 (migration V43 adds a nullable column with a CHECK to an existing table; no existing row changes).
- L4 (2026-11-30): T2 frontend built. Field errors reuse the generic catalog texts («Este dato es demasiado largo.», «Este dato no es válido.»); the help text states the exact format. No separate axe run beyond the existing gate.
