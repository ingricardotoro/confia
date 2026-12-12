# Corte: aplicar saldo a favor a deuda (payments, corte 3)

Fase F4, entregable 8: «Saldos a favor y reembolsos: aplicar a deuda futura, transferir a un hermano o reembolsar, cada uno con su
asiento (brecha A6)». El entregable se divide en tres cortes (decisión del propietario, 2026-12-11): este primero aplica el saldo a
favor a cargos del mismo estudiante; los siguientes son la transferencia a un hermano y el reembolso. Sigue a `payments-register` y
`payments-reversal`. Entrega: backend y contrato, luego pantallas, en PR encadenados a `main`.

## Objetivo

Que el dinero que un estudiante pagó de más deje de quedar suelto: una persona aplica ese remanente a los cargos abiertos del mismo
estudiante, del más antiguo al más nuevo, y esos cargos quedan pagados o con menos saldo, sin que nadie toque el monto del pago.

## Reglas e invariantes

1. **Qué es el saldo a favor aplicable.** La suma, por moneda, de lo no aplicado de los pagos `confirmed` del estudiante (monto menos
   sus aplicaciones). Un pago `declared`, `rejected` o `reversed` no aporta. INV-18: las aplicaciones de un pago nunca superan su
   monto (el disparador de V35/V46 ya lo exige).
2. **Sin asiento nuevo en el libro.** El remanente de un pago ya quedó en el libro cuando se registró el pago (asiento `PAYMENT` por el
   total, `docs/cortes/ledger-core.md`): el saldo a favor es el saldo negativo de la subcuenta del estudiante. Aplicarlo solo crea
   filas de aplicación (`payments_payment_allocation`) del pago al cargo. Supuesto pendiente de validar con la contabilidad: si exige
   reclasificar el saldo a favor a un pasivo, se agrega el asiento en un corte posterior.
3. **Acción manual, nunca automática** (decisión del propietario): la aplicación ocurre solo cuando una persona la pide
   («el remanente nunca se reparte solo», `docs/ui-ux/04-patrones-de-interaccion.md`). Facturar un cargo no consume saldo a favor.
4. **Orden.** Los pagos aportan del más antiguo al más nuevo (fecha de recepción, luego registro, luego id). Los cargos reciben con el
   mismo orden que el registro de pagos (`AllocationPlan`: vencimiento, inicio del período, concepto, id). Solo cargos activos, no
   anulados, de la misma moneda y con saldo (total menos aplicaciones de pagos no reversados menos ajustes aprobados).
5. **Todo o lo que alcance.** Se aplica todo el saldo a favor que quepa en los cargos abiertos; si no hay cargos abiertos o no hay
   saldo a favor, la solicitud se rechaza (`nothing-to-apply`) y nada se escribe.
6. **Transacción y bloqueo** (reglas 6 y 7 de CLAUDE.md): `Idempotency-Key` obligatoria; una transacción; primero se bloquea la
   subcuenta del estudiante (`lockStudentAccounts`, ADR-0010), luego se leen pagos y cargos. La misma clave con el mismo cuerpo
   repite la respuesta; con otro cuerpo, `idempotency-payload-mismatch`.
7. **Registro de la aplicación.** Una tabla de solo inserción, `payments_credit_application` (estudiante, moneda, monto total, quién,
   cuándo, clave y huella), y la relación de cada fila de aplicación creada con su aplicación. RLS por institución.
8. **Permiso** `payments:create`. Aislamiento por institución; un estudiante de otra institución es 404.
9. **Auditoría**: `payments.credit.applied` con estudiante, moneda, monto y los pares pago-cargo.
10. **Reverso posterior.** Si después se reversa un pago cuyo remanente se aplicó, sus aplicaciones dejan de contar (como ya hace el
    reverso) y esos cargos vuelven a quedar abiertos: el libro y los cargos siguen coherentes.

## Endpoints (`/api/v1/payments`)

- `GET /credit?studentId=` (`payments:read`): saldo a favor aplicable por moneda y la vista previa de los cargos que lo recibirían.
- `POST /credit-applications` (`payments:create`, `Idempotency-Key`): cuerpo `{ studentId, currency }`; responde 201 con la
  aplicación y sus pares pago-cargo-monto.
- `GET /credit-applications?studentId=` (`payments:read`): historial paginado en el servidor.

## Pantallas

- En el estado de cuenta del estudiante, cuando hay saldo a favor aplicable y cargos abiertos: «Aplicar saldo a favor», con un
  diálogo que muestra el monto y la vista previa de los cargos (importes del servidor) y confirma. Sin permiso, la acción no aparece.
- Historial de aplicaciones del estudiante. Estados de carga, vacío, error y éxito; textos en el catálogo `es-HN`.

## Casos límite

- Sin saldo a favor o sin cargos abiertos: 422 `nothing-to-apply`.
- Saldo a favor mayor que la deuda: se aplica lo que cabe, el resto sigue a favor.
- Dos monedas: cada solicitud aplica una moneda.
- Dos solicitudes simultáneas: el bloqueo de la subcuenta las ordena; la segunda ve lo ya aplicado.
- Un cargo anulado o un pago reversado entre la vista previa y la confirmación: la aplicación se calcula de nuevo bajo el bloqueo.

## Criterio de aceptación

Un estudiante con un pago de L 1,500.00 aplicado a un cargo de L 1,000.00 y luego un cargo nuevo de L 800.00: al aplicar el saldo
a favor, el cargo nuevo queda con L 300.00 pendientes, el saldo a favor aplicable queda en cero, el saldo del libro no cambia y la
aplicación aparece en la bitácora y en el historial.

## Decisiones del propietario (2026-12-11)

- Tres cortes: aplicar primero, luego transferir a un hermano, luego reembolsar («Three cuts, apply first (Recommended)»).
- Aplicación manual por antigüedad («Manual action (Recommended)»).

## Lo que se construyó

### Backend y contrato (T1)

- **Migración V47** (`payments_credit_application` y `payments_credit_application_line`): solo inserción, RLS forzada por
  institución, disparadores de solo inserción y de `TRUNCATE`, permisos como V46. La base rechaza una aplicación escrita por otra
  cuenta que la de la sesión, una clave repetida, un vínculo a una asignación que no se creó en la misma transacción (una
  asignación de un registro nunca se reclama después) o de otro estudiante o moneda, y una aplicación que al cierre de la
  transacción no sea exactamente la suma de sus asignaciones vinculadas. La tabla de asignaciones no se tocó: los límites de
  INV-17 e INV-18 son los de V35 y V46. El vínculo lleva una `position` para que la repetición de la solicitud liste las líneas
  en el mismo orden.
- **Dominio** (`CreditSource`, `CreditApplicationPlan`, `CreditApplication`, `NothingToApplyException`): el saldo de cada pago es
  su monto menos sus asignaciones; los pagos aportan por fecha de recepción, registro e identificador, y cada uno se reparte con
  `AllocationPlan` sobre los cargos abiertos, así que el orden de los cargos es exactamente el del registro de pagos. Un pago
  nunca se aplica dos veces al mismo cargo (la base guarda una asignación por pago y cargo): el par existente se omite. El
  instante de la aplicación se trunca a microsegundos, como la base, para que la repetición dé la misma respuesta.
- **Casos de uso**: `ViewStudentCredit` (vista previa, `payments:read`), `ApplyStudentCredit` (una transacción del componente
  transaccional, subcuenta del estudiante bloqueada primero con `lockStudentAccounts`, lectura bajo el bloqueo, clave y huella
  permanentes con la cuenta incluida, auditoría `payments.credit.applied` con estudiante, moneda, monto y los pares
  pago-cargo-monto) y `ListCreditApplications` (historial paginado en el servidor, orden por `appliedAt` o `amount`). La lectura
  de cargos abiertos (`OpenCharges`) se extrajo de `PaymentPoster` y la comparten el registro de pagos y esta aplicación, de modo
  que ambos restan los mismos ajustes aprobados e ignoran las asignaciones de pagos reversados. No se escribe nada en el libro.
- **Endpoints**: `GET /api/v1/payments/credit?studentId=` (el saldo por moneda, lo aplicable, lo que quedaría y la vista previa
  con concepto, período y vencimiento de cada cargo), `POST /api/v1/payments/credit-applications` (`{studentId, currency}`, 201) y
  `GET /api/v1/payments/credit-applications?studentId=` (paginado, `size` máximo 200). Solo se listan las monedas en que el
  estudiante tiene saldo; sin saldo la lista viene vacía. Código de problema nuevo `nothing-to-apply` (422). La repetición con
  otro cuerpo o con otra cuenta responde `idempotency-payload-mismatch`, el código que ya usa el resto de las escrituras.
- **Pruebas**: unitarias del dominio (cero, más saldo que deuda, más deuda que saldo, varios pagos, dos monedas, centavos,
  orden); de integración `ApplyCreditIT` (criterio de aceptación con cifras de la fixture: pago de L 1,380.00, cargo de L 880.00
  y uno nuevo de L 880.00 dan L 380.00 pendientes, saldo aplicable en cero, saldo del libro sin cambio, sin asiento nuevo y con
  fila de bitácora; concurrencia de dos aplicaciones y de una aplicación con un registro; misma clave; RLS; reverso posterior,
  que reabre ambos cargos; solo inserción y reglas de la base) y de los endpoints en `PaymentEndpointsIT` (permisos, 404 de otra
  institución, clave permanente, validación).
- **Contrato**: `apps/api/openapi/admin.openapi.json` regenerado (tres operaciones nuevas, 145 en total); `packages/contracts`
  regenerado con orval y sin cambios que comprometer (es salida generada).
- Pendiente de validar con la contabilidad (supuesto de la regla 2): si exige reclasificar el saldo a favor como pasivo, el
  asiento se agrega en un corte posterior. El saldo a favor no se limita por el alcance del cajero: es un dato del estudiante, no
  de un pago.

### Pantallas (T2)

(Pendiente.)
