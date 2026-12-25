Objective: fiscal sequence continuity report (F5 deliverable 8): per CAI range, prove no unjustified gap exists and show every voided number with its approved decision; read-only; provisional values pending the accountant (R02).
Branch: feat/invoicing-sequence-continuity (from main 27d3a88d). Slice note: docs/cortes/invoicing-sequence-continuity.md (business specification). Delivery: stacked to main, one PR per task. Runners: Maven (JUnit, Testcontainers, ArchUnit, JaCoCo) in apps/api; Vitest, eslint, tsc in admin-web; Playwright e2e and the axe gate in CI.

## Specs

- S1. What the report computes: slice note «Unidad», «Cifras por rango», «Hueco justificado», «Hueco sin justificar», «Contador adelantado», «No utilizados»; INV-26, INV-28; docs/04 §4.4 and §11. Owner (2026-12-25): "si, me parece bien" to the provisional values (one row per CAI range grouped by establishment, emission point and document type; a gap is justified only by a voided invoice with an APPROVED decision; counter ahead of the last document is a severe integrity defect; unused tail numbers shown apart as «no utilizados», not gaps; reason text never shown).
- S2. Who sees it: slice note «Permisos» (reporting:read and invoicing:read, whole institution, RLS isolation, no personal data).
- S3. API: slice note «Endpoints» (list of ranges with continuity figures filterable by document type and range status, server-side paging; detail of a range with its voided numbers, decisions and unjustified gaps).
- S4. Screens: slice note «Pantallas» (area «Reportes», entry «Continuidad de correlativos», list and detail; es-HN, AA, states).
- S5. Quality and docs: tests first for every rule and the slice note's «Casos límite», RLS isolation, OpenAPI and contracts, slice note «Construido», docs/09 progress line.

## Tasks

- [ ] T1 (S1, S2, S3, S5) backend read model and API, branch feat/invoicing-sequence-continuity: continuity query per CAI range (jOOQ, invoicing infrastructure), use cases, two GET endpoints with both permissions, OpenAPI and contracts, tests (edge cases, RLS isolation, counter-ahead seeded in test), slice note «Construido (T1)». Route: delegated (context backstop). Risk: item 2 (new permissioned routes and a cross-institution read) → independent verifier.
- [ ] T2 (S4, S5) admin-web, branch feat/invoicing-sequence-continuity-screens: «Reportes» area, list and detail, e2e and a11y matrix, docs/09 line. Route: delegated (context backstop). Risk: none (UI).

## Log

- L1 (2026-12-25): "excelente, que fase sigue en el plan de trabajo?" → still F5; recommended deliverable 8; owner: "si, sigamos con el entregable 8".
- L2 (2026-12-25): read-only mapping: no reporting module or report endpoint exists; reporting:read and reporting:export already assigned (StaffRole); the V52/V53/V56 insert trigger requires sequence_number = current_number = previous max + 1 per range, and a rollback undoes both, so committed gaps between documents cannot arise; voided requires an APPROVED decision in the same transaction (posting_xid); app role may update current_number, so only a counter-ahead mismatch is conceivable; invoices and credit notes use separate ranges; no CSV export anywhere; UI spec places the report at /reportes/correlativos under «Reportes». Parent proposed provisional values; owner: "si, me parece bien".
