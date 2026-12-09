# Feature: payments-reversal (F4 deliverable 9)

Objective: reverse a confirmed payment with a reason and approval by another person; cash only while its session is open.
Branch: `feat/payments-reversal`. Delivery: stacked-to-main (cached), backend then frontend, sliced into reviewable PRs. Runners: Maven (JDK 25, Testcontainers, targeted tests), Vitest, Playwright.

## Specs

- S1: The cut note `docs/cortes/payments-reversal.md` is the specification of this cut: every rule, endpoint, screen, edge case and acceptance criterion in it.
- S2: Roadmap text verbatim: "9. Reverso de pago con motivo y aprobación."
- S3: Owner decisions verbatim (2026-12-08, option labels as chosen): cash "Solo con sesión abierta (Recommended)"; approver "payments:approve (Recommended)". Meaning: a cash payment is reversed only while its own cash session is open, writing a `PAYMENT_OUT` movement there (cash returned from the drawer, or never received: duplicate or mistyped registration); approval needs `payments:approve` and a person other than the requester.
- S4 (assumption, from the docs, not an owner decision): full reversal only (ADR-0007); requester holds `payments:void` (cashier excluded, docs/03 rule 4); 72-hour expiry; fixed ledger reason with the typed reason only in the request table; effective date is the approval day in America/Tegucigalpa.

## Tasks

- T1 [S1, S3, S4] backend: migration V46 (reversal request + insert-only decision tables, RLS, triggers: requester and decider are the session account, decider is not the requester, 72 hours, approval names the REVERSAL posted in the same transaction, payment status `confirmed -> reversed` only with that approval, `PAYMENT_OUT` cash movement in the payment's own open session; allocation sum, allocated-by-charge reads and charge-void guard ignore reversed payments), domain, use cases (request, approve, reject, list, get), jOOQ adapters, cashbox port for the outgoing movement, web, permissions (`payments:void`, `payments:approve`), problem codes, audit, idempotency, tests, OpenAPI snapshot, contracts regenerated. Route: delegated (context backstop, confia-backend-dev). Status: pending.
- T2 [S1] frontend: `DestructiveConfirmDialog` in packages/ui with its stories and a11y states, «Solicitar reverso» on the confirmed payment detail (`payments:void`), inbox «Reversos de pago» and detail with approve/reject gated on `payments:approve` and not-the-requester, «Reversado» status, i18n, simulated API, journey. Route: delegated (context backstop, confia-frontend-dev). Status: pending, depends on T1.

## Log

- L1 (2026-12-08): "el 1" (start the payment reversal cut, after "si" to continue with F4).
- L2 (2026-12-08): mapping done (explorer): `LedgerPostingApi.reverseCharge` mirrors any non-reversal transaction of the caller module, so payments can reverse its PAYMENT transaction; V35 allocation trigger, charge-void guard and `JooqPaymentAllocationRepository.allocatedByCharge`/`chargeHasAllocations` ignore payment status and must exclude reversed payments; `PaymentStatus` has no REVERSED and the V35 status guard only moves forward from declared; `payments:void` exists unused; `MovementType` has no outgoing payment; latest migration V45; `DestructiveConfirmDialog` does not exist.
- L3 (2026-12-08): owner decisions S3 through two questions; cut note written. Forecast well over 400 authored lines; strategy stacked-to-main. Risk for T1: item 1 (migration with triggers on financial tables, payment status transition), item 2 (permissions, four-eyes guard), item 4 (locks on student account and cash session).
