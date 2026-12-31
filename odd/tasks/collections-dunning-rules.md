Objective: first F6 slice (deliverables 1 and 3, thin): configure the institution's late-fee (mora) rule with double control and simulate its calculation line by line for a student's overdue charges, WITHOUT applying any surcharge to the ledger.
Branch: feat/collections-dunning-rules (from main 97f9ed97). Slice note: docs/cortes/collections-dunning-rules.md (business specification). Delivery: stacked to main, one PR per task (backend, then screens). Runners: Maven (JUnit, jqwik, Testcontainers, ArchUnit, JaCoCo, PIT) in apps/api; Vitest, eslint, tsc in admin-web; Playwright e2e and the axe gate in CI.

## Specs

Owner approval (2026-12-31): "si, la apruebo como esta", to this proposal (quoted verbatim):

- S1. Calculation unit and base: "Por cargo vencido. Cada cargo vencido genera su propio recargo; no se calcula sobre el saldo total de la cuenta." "Base: el saldo pendiente del cargo en la fecha de corte, después de los pagos parciales."
- S2. Fee: "Recargo: un monto fijo o un porcentaje de esa base, aplicado una sola vez cuando terminan los días de gracia." "Sin mora sobre mora en este corte." "Tope: un monto máximo por cargo."
- S3. Dates and rounding: "Días de gracia: días calendario contados desde el vencimiento, con la fecha de Honduras." "Redondeo: el cálculo se hace con cuatro decimales y el recargo se redondea una sola vez a dos, con la mitad hacia arriba."
- S4. Exemptions: "Exenciones: las becas que la regla marque como exentas no pagan recargo."
- S5. Validity: "Una regla activa por institución, con fecha de inicio de vigencia."
- S6. Double control: "La regla la registra quien tenga el permiso nuevo `collections:configure` (Administrador y Super Administrador)." "La activa otra persona, con el permiso `collections:approve` que ya existe."
- S7. Out of scope: "Impuesto sobre ventas: queda fuera de este corte. Si el recargo lleva ISV o necesita factura, se lo preguntamos al contador." The slice "Configura la regla y simula el cálculo con su desglose, y no aplica ningún recargo."
- S8. Quality and docs (repository policy, CLAUDE.md): tests first with explicit edge cases (zero, negative, rounding, other currency, concurrency) for every financial rule; RLS isolation between institutions; every write audited; OpenAPI and packages/contracts regenerated; slice note «Construido»; new invariants in docs/02; docs/03 §5.2 dated note for the new permission; docs/09 progress line.

Assumptions (parent, within the approved scope; owner may correct):
- A1. The simulation runs for one student at a cutoff date (default today, Honduras) against the active rule or a pending one, listing every charge with pending balance > 0 and due date before the cutoff: due date, pending balance, days late, grace end, exempt or not and why, raw fee, cap applied, rounded fee; plus the total. It is read-only and persists nothing.
- A2. Activating a rule whose validity starts after the active rule's start closes the earlier rule the day before; rules are never edited or deleted (a pending rule may be discarded).
- A3. "Monto fijo" and the cap are in the charge's currency; a rule carries one currency (HNL) and a charge in another currency is shown as not applicable, never converted.

## Tasks

- [ ] T1 (S1-S8, A1-A3) backend (branch feat/collections-dunning-rules): new `collections` module (domain, application, infrastructure, web), migration V57, permission `collections:configure`, register / list / detail / activate / discard / simulate endpoints, audit, OpenAPI and contracts, problem codes and translations, slice note with «Construido (T1)», invariants in docs/02, docs/03 dated note. Route: delegated (context backstop: the module mirrors the CAI ranges slice and needs broad reading). Risk: item 2 (new permission and permissioned routes, double control) → own commit for the permission and an independent verifier.
- [ ] T2 (S1-S8) admin-web (branch feat/collections-dunning-rules-screens): «Cobranza» area, «Reglas de mora» `/cobranza/reglas` list, register form, activate and discard, simulation view with the breakdown; es-HN, AA, states; e2e and a11y; docs/09 line. Route: to decide after T1 (context backstop expected). Risk: none (UI) unless permissions wiring changes.

## Log

- L1 (2026-12-31): "el contador me dara sus respuestas en un par de dias, seria posible que podamos avanzar en otro modulo?" → options offered; owner chose "F6 Cobranza y mora (Recomendado)" (thinnest first slice: configure the mora policy and simulate the calculation with its breakdown, no surcharge applied).
- L2 (2026-12-31): read-only map: no `collections` code exists; `collections:create/read/update/void/approve/export` already in kernel `Permission.java:68-70`; `TransactionKind.LATE_FEE` exists (V30 CHECK); `docs/02:291` defines `DunningRule` (graceDays, feeType fixed|percentage, feeValue, capAmount, compounds, appliesToConceptIds, exemptScholarshipIds, suspendedByActivePromise, validFrom, validTo) with no invariant for it (only INV-36, promises); charges store `due_on` and NUMERIC(14,4) amounts at cents, no overdue status; double control mirrors the CAI ranges slice (configure vs approve-configuration, DB CHECK approver <> registrant); roles in `StaffRole.java` guarded by `PermissionMatrixParityTest` and docs/03 §5.2; next migration V57; navigation `/cobranza/reglas` in docs/ui-ux/04:107-113. Contradictions noted: late fees paid first (ui-ux/04:537) vs payment ordering without that rule; glossary suspends the fee unconditionally vs optional `suspendedByActivePromise`.
- L3 (2026-12-31): owner approved the proposal: "si, la apruebo como esta" (S1-S7).
