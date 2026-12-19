Objective: first F5 slice: register SAR CAI ranges, activate them under dual control, and show their consumption, with provisional fiscal values.
Branch: feat/invoicing-cai-ranges (from main 874bbb42). Delivery: ask-on-risk (chain strategy asked before the first PR). Runners: Maven failsafe/surefire (`./mvnw -pl app -am verify`), Vitest, Playwright e2e, eslint, tsc.
Design source of truth: docs/cortes/invoicing-cai-ranges.md.

## Specs

- S1. Scope: "si, iniciemos con la facturacion SAR de honduras". First slice per the slice note: register, list, detail, activate, suspend CAI ranges, consumption dashboard; no issuance.
- S2. Provisional values: owner answered "Aún no: avanzar con provisional (Recommended)": formats and thresholds marked PENDIENTE DE VALIDACIÓN in docs/04 stay provisional; no real fiscal document is issued until validated.
- S3. Permission: owner answered "Nuevo invoicing:configure (Recommended)": a new permission `invoicing:configure` for Accounting and Super Administrator only, added to docs/03 §5.2 matrix, StaffRole and the parity test; registration requires it; activation requires `invoicing:approve` by an actor different from the registrant (docs/03 §5.3).
- S4. Data rules: docs/04 §3 table as `invoicing_cai_range` (V51), composite key with institution, RLS isolation, CHECK statuses, immutable SAR-authorized columns and no DELETE enforced by trigger, at most one active range per (institution, establishment, emission point, document type), no overlapping ranges for the same combination (assumption), expired derived from today in Honduras.
- S5. Admin UI: entry "Rangos CAI" in the Configuración module: list with consumption bar, days remaining and alert level; registration form; detail with Activar/Suspender gated by permission and hidden from the registrant. i18n es-HN, AA.
- S6. Quality: endpoint ITs (isolation, permissions, dual control, edge cases in the slice note), unit tests for consumption and levels, OpenAPI and contracts regenerated, audit on every write, e2e journey, slice note "Construido" sections, roadmap line.

## Tasks

- [x] T1 (S3) permission `invoicing:configure`: kernel enum, StaffRole, docs/03 matrix, parity test, admin-web permission type. Route: delegated (context backstop). Risk: item 2. Commit f71451d3.
- [ ] T2 (S1, S2, S4, S6) backend: V51 migration, domain, use cases, jOOQ adapter, controller, audit, ITs, OpenAPI + contracts. Route: delegated (context backstop). Risk: item 2 (RLS).
- [ ] T3 (S5, S6) admin-web screens and navigation entry. Route: delegated (context backstop).
- [ ] T4 (S6) e2e journey, slice note Construido sections, roadmap line. Route: delegated (context backstop).

## Log

- L1 (2026-12-18): "si, iniciemos con la facturacion SAR de honduras"
- L2 (2026-12-18): docs/04 is Proposal v1.0 with PENDIENTE DE VALIDACIÓN items; owner chose "Aún no: avanzar con provisional (Recommended)". docs/03 §5.3 requires dual control for fiscal configuration; `invoicing:create` is also held by Cashier, so the owner chose "Nuevo invoicing:configure (Recommended)".
- L3 (2026-12-18): Route evidence: the parent session is past the long-session backstop, so each unit goes to one bounded writer in sequence (units depend on each other: contracts come from the backend). Forecast about 3,000 authored changed lines, above the 400 budget: chain strategy to be asked. The navigation entry goes under Configuración because all five launcher accents are in use; an own "Facturación" tile can come with issuance.
- L4 (2026-12-18): owner chose "Cadena con tracker (Recommended)": feature-branch chain. Tracker feat/invoicing-cai-ranges holds the slice note and this document; children feat/invoicing-cai-ranges-0N-<task> per task, each based on its parent.
- L5 (2026-12-18): T1 by confia-backend-dev on feat/invoicing-cai-ranges-01-configure-permission, commit f71451d3. RED: PermissionTest compile failure on INVOICING_CONFIGURE; GREEN: PermissionTest 10, StaffRoleTest 23, ListRolePermissionsTest 9, PermissionMatrixParityTest 8, DocumentationNotesTest 22, CurrentSessionEndpointIT 17, RolesReportEndpointIT 17, all 0 failures. Parent spot check: PermissionTest 10/0. docs/03 §5.2 matrix letter G = configure. admin-web permission-codes.ts deferred to T3 (its test requires the code to appear in admin.openapi.json, which T2 adds). RDD: assessed high (escalated item 2); owner chose "Revisar este cambio"; risk + reliability lenses approved with no findings; acknowledged. Independent verifier for item 2 deferred to one feature-end verifier covering T1 and T2.
