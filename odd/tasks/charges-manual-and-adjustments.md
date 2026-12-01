# Feature: charges-manual-and-adjustments (F3 deliverables 8 and 10)

Objective: manual charges with a mandatory reason and four-eyes approval (cut 4a), and in-favor adjustments on a charge approved by someone other than the requester (cut 4b).
Branch: `feat/charges-manual-charges` (4a), then `feat/charges-adjustments` (4b). Delivery: stacked-to-main, backend PR then frontend PR per cut. Runners: Maven (JDK 25, targeted tests), Vitest, Playwright.

## Specs

- S1: The cut note `docs/cortes/charges-manual-charges.md` is the specification of cut 4a: every rule, endpoint, screen, edge case and acceptance criterion in it.
- S2: The cut note `docs/cortes/charges-adjustments.md` is the specification of cut 4b, same scope.
- S3: Roadmap text verbatim: "8. Cargos manuales con motivo obligatorio y aprobación." and "10. Ajustes administrativos con motivo y aprobador distinto del solicitante."
- S4: Owner decisions verbatim (2026-11-30): manual charge approval "Siempre otra persona"; adjustment "Solo a favor, sobre un cargo"; roles "Cargos entre pares; ajustes al Super Admin"; expiry "Expiran a las 72 h, sin aviso"; manual charge content "Concepto, mes, monto, vence" (tax applied by the server with the concept's rate in effect).
- S5 (assumption, recorded in 4b): an adjustment does not reverse tax; the fiscal correction of an invoiced charge is a credit note (F5). To validate with accounting.

## Tasks

- T1 [S1, S3, S4] cut 4a backend: migration V44 (request + insert-only decision tables, triggers: self-approval, decided_by = session actor), domain, use cases (request, approve, reject, list, get), jOOQ adapters, web, permissions wiring, audit, idempotency, tests, OpenAPI snapshot. Route: delegated (context backstop, confia-backend-dev). Status: implemented and verified by the writer (uncommitted; parent owns git and the commit). Evidence in L4.
  Commit `d2d9c3fc`. Independent verifier (items 1, 2, 4): S1, S3, S4 met, no blockers (L5).
- T2 [S1] cut 4a frontend: request form from student charges, requests inbox, detail with approve/reject gated on charges:approve and not-the-requester, i18n, test doubles, e2e journey. Route: delegated (context backstop, confia-frontend-dev). Status: pending.
- T3 [S2, S4, S5] cut 4b backend. Status: pending.
- T4 [S2] cut 4b frontend. Status: pending.

## Log

- L1 (2026-11-30): "si, sigamos con los cargos manuales y ajustes de F3"
- L2 (2026-11-30): mapping done (explorer): no manual-charge or adjustment code exists; `TransactionKind.ADJUSTMENT` and the V30 reason CHECK exist; `CHARGES_APPROVE`/`LEDGER_APPROVE` exist; reusable four-eyes pattern is scholarships (`DecideAward`, `SelfApprovalForbiddenException`, V36 triggers); latest migration V43; V32 charge CHECKs force period day 1, label YYYY-MM, pricing_date = period_start.
- L3 (2026-11-30): owner decisions S4 taken through four questions; cut notes written. Forecast: well over 400 authored lines per cut; strategy stacked-to-main (cached from previous cuts). Risk for T1/T3: item 1 (new migration with triggers on financial tables) and item 2 (permissions, four-eyes guard).
- L4 (2026-12-01, T1 writer, S1 S3 S4 covered): V44 (request and insert-only decision tables, RLS, triggers for author, second person, 72 hours, enrollment, charge-matches-request, deferred MANUAL-charge-needs-approval), domain (`ManualChargeRequest`, `ManualChargeDecision`, `ManualChargeReason`, status derived), use cases `RequestManualCharge`, `DecideManualCharge` (approve and reject), `ViewManualCharges`, jOOQ adapter, `ManualChargeController` (5 routes under `/api/v1/charges/manual-charge-requests`), `ChargePostings` extracted from `ExecuteAccrualRun` so accrual and manual charges post the same entries, 5 new problem codes (`approval-expired`, `manual-charge-already-decided`, `manual-charge-terms-changed`, `manual-charge-tax-unavailable`, `student-not-enrolled`) with their `problems.properties` entries, registry tests, OpenAPI snapshot (+737 lines, 132 operations) and contracts regenerated. Observed: unit `ManualCharge*Test` 31 green; `ManualChargeIT` 21, `ManualChargeTriggersIT` 9, `ManualChargeEndpointsIT` 8 green; regression green: ChargeVoidIT 18, ChargeVoidEndpointsIT 7, Accrual*IT 105, StatementEndpointsIT 7, ViewStudentStatementIT 7, ChargesIntegrityIT 7, ChargePlanEndpointsIT 20, RegisterPaymentIT 30, CurrentSessionEndpointIT 17; PermissionedEndpointsTest, PublicRouteAllowListTest, OpenApiContractSnapshotTest (28), ProblemCodeTest (180), ProblemCatalogCoverageTest, architecture and Spring Modulith tests green; `pnpm -C packages/contracts typecheck` and `test` green. Deviations in the cut note section "Lo que se construyó". Risk: item 1 (migration with triggers on financial tables), item 2 (permissions and four-eyes guard), item 4 (locks and a decision race resolved by a unique constraint).
- L5 (2026-12-01): independent verifier (confia-security-auditor) on `ca394e6a..d2d9c3fc`: S1, S3, S4 met, no blockers; accrual postings identical after the `ChargePostings` extraction; ManualCharge* tests, Accrual*IT and ChargeVoidIT re-run green (161 IT, 33 unit). Advisories kept open: (a) V44:181 the 72-hour trigger check trusts the client-supplied `decided_at` (direct SQL as the app role could backdate; the API uses the server clock); (b) `DecideManualCharge` takes the sub-account lock before the second-person check; (c) approval does not re-check the student's enrollment. Next: T2.
