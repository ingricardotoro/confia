# Feature: payments-credit-apply (F4 deliverable 8, cut 1 of 3)

Objective: apply a student's unallocated payment remainder (credit balance) to their open charges, manually, oldest first.
Branch: `feat/payments-credit-apply`. Delivery: stacked-to-main (cached from payments-reversal), backend then frontend. Runners: Maven (JDK 25, Testcontainers, targeted tests), Vitest, Playwright.

## Specs

- S1: The cut note `docs/cortes/payments-credit-apply.md` is the specification of this cut: every rule, endpoint, screen, edge case and acceptance criterion in it.
- S2: Roadmap text verbatim: "8. **Saldos a favor y reembolsos**: aplicar a deuda futura, transferir a un hermano o reembolsar, cada uno con su asiento (brecha A6)."
- S3: Owner decisions verbatim (2026-12-11, option labels as chosen): slicing "Three cuts, apply first (Recommended)"; apply mode "Manual action (Recommended)". Meaning: this cut only applies credit to the same student's charges; a person with `payments:create` triggers it; the credit goes to the oldest open charges in the same order as payments; never automatic on billing.
- S4 (assumption, from the docs, not an owner decision): no ledger entry (the credit is already the negative student receivable, docs/cortes/ledger-core.md), pending accountant validation; no second-person approval (no money leaves).

## Tasks

- T1 [S1, S3, S4] backend: migration V47 (`payments_credit_application` insert-only + link to the allocation rows it created, RLS, grants), domain (credit available per currency, plan over payments oldest first and charges in `AllocationPlan` order), use cases (view credit + preview, apply, list history), jOOQ adapters, web, problem code `nothing-to-apply`, audit `payments.credit.applied`, idempotency, tests (unit + IT incl. concurrency, RLS, reversal afterwards), OpenAPI snapshot, contracts regenerated. Route: delegated (context backstop, confia-backend-dev). Status: built, verification pending; commits 5104af83 (V47), 3f4478cd, 5eaa1f07, c8e2fa9c, 6e157d62, docs d8204bcf.
- T2 [S1] frontend: «Aplicar saldo a favor» on the student statement with preview dialog, history, i18n, simulated API, journey and axe entries. Route: delegated (context backstop, confia-frontend-dev). Status: pending.

## Log

- L1 (2026-12-11): "the next f4 deliverable" (after main CI green; deliverable 8, credit balances and refunds).
- L2 (2026-12-11): mapping done (explorer): overpayment already accepted; remainder is derived (`PaymentCoverage`), never stored, and posted as part of the `PAYMENT` entry, so the credit is the negative student receivable; nothing applies it later; charges' owed amount ignores credit; V35/V46 allocation trigger already accepts later allocations of a confirmed payment to a charge of the same student and currency, capping per payment and per charge; latest migration V46; no refund permission; no published sibling lookup.
- L3 (2026-12-11): owner decisions S3 through two questions; cut note written. Forecast well over 400 authored lines; strategy stacked-to-main. Risk for T1: item 1 (migration, new allocation rows on financial data), item 4 (lock on the student account).
- L4 (2026-12-11): T1 built by the backend writer (S1, S3, S4). Evidence reported: CreditApplicationPlanTest 23, ApplyCreditIT 15, ReversePaymentIT 24, RegisterPaymentIT 30, PaymentEndpointsIT 19, CurrentSessionEndpointIT 17, MultiTenantSchemaIT 12, LedgerCoreIT 21, ChargeVoidIT 18, AdjustmentIT 21, ArchUnit/Modulith, contracts and admin-web typecheck green. Parent spot check ApplyCreditIT 15/15. Writer notes: RED observed only for the microsecond replay fix (domain tests written with the code); acceptance test uses 1,380/880 instead of the note's literal numbers (fixture tax); replay with another body answers the existing `idempotency-payload-mismatch`; a payment already allocated to a reopened charge is skipped for that pair (one allocation per pair); T2 needs `nothing-to-apply` in problem-keys.ts and admin.json. Edits outside the surface: PermissionedEndpoints.java, problems.properties, OpenApiContractSnapshotTest, PublicRouteAllowListTest. RDD assess over aa18ca75..HEAD: high, review due. Independent verifier launched (items 1, 2, 4).
