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

- T1 [S1, S3, S4] cut 4a backend: migration V44 (request + insert-only decision tables, triggers: self-approval, decided_by = session actor), domain, use cases (request, approve, reject, list, get), jOOQ adapters, web, permissions wiring, audit, idempotency, tests, OpenAPI snapshot. Route: delegated (context backstop, confia-backend-dev). Status: pending.
- T2 [S1] cut 4a frontend: request form from student charges, requests inbox, detail with approve/reject gated on charges:approve and not-the-requester, i18n, test doubles, e2e journey. Route: delegated (context backstop, confia-frontend-dev). Status: pending.
- T3 [S2, S4, S5] cut 4b backend. Status: pending.
- T4 [S2] cut 4b frontend. Status: pending.

## Log

- L1 (2026-11-30): "si, sigamos con los cargos manuales y ajustes de F3"
- L2 (2026-11-30): mapping done (explorer): no manual-charge or adjustment code exists; `TransactionKind.ADJUSTMENT` and the V30 reason CHECK exist; `CHARGES_APPROVE`/`LEDGER_APPROVE` exist; reusable four-eyes pattern is scholarships (`DecideAward`, `SelfApprovalForbiddenException`, V36 triggers); latest migration V43; V32 charge CHECKs force period day 1, label YYYY-MM, pricing_date = period_start.
- L3 (2026-11-30): owner decisions S4 taken through four questions; cut notes written. Forecast: well over 400 authored lines per cut; strategy stacked-to-main (cached from previous cuts). Risk for T1/T3: item 1 (new migration with triggers on financial tables) and item 2 (permissions, four-eyes guard).
