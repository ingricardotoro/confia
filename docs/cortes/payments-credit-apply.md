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
   repite la respuesta; con otro cuerpo, `idempotency-key-reused`.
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

(Pendiente.)
