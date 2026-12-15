# Corte: reembolsar saldo a favor (payments, corte 5)

Fase F4, entregable 8: «Saldos a favor y reembolsos: aplicar a deuda futura, transferir a un hermano o reembolsar, cada uno con su
asiento (brecha A6)». Tercero y último de los cortes del entregable (decisión del propietario, 2026-12-11). Sigue a
`payments-credit-apply` y `payments-credit-transfer`, y reutiliza el flujo de solicitud y decisión de `payments-reversal`. Entrega:
backend y contrato, luego pantallas, en PR encadenados a `main`.

## Objetivo

Que el saldo a favor de un estudiante se devuelva a un encargado, en efectivo o por transferencia: una persona lo solicita, otra lo
aprueba y, cuando el dinero sale de verdad, un cajero o quien hizo la transferencia lo registra como entregado; recién ahí se escriben
el asiento y, si es efectivo, la salida de caja.

## Reglas e invariantes

1. **Medio** (decisión del propietario): efectivo o transferencia, elegido al solicitar.
2. **Roles** (decisión del propietario), como los cortes 1 y 2: solicita `payments:void` con estudiante, encargado, medio, monto y motivo
   de 20 a 500 caracteres; aprueba o rechaza `payments:approve`, siempre otra persona (403 `self-approval-forbidden`, en el caso de uso
   y por disparador). Rechazar exige motivo. La decisión vence a las 72 horas de la solicitud, derivado al leer (409
   `approval-expired`). `docs/03-seguridad.md` se actualiza para decir lo mismo.
3. **Destinatario** (decisión del propietario): un encargado con vínculo vigente con el estudiante (`guardians` publica la consulta). En
   una transferencia se registran solo banco y referencia al entregar; no se guarda número de cuenta.
4. **Monto** (supuesto, como el corte 2): parcial o total, mayor que cero, en HNL a escala de la moneda, no mayor que el saldo a favor
   disponible (422 `refund-exceeds-available`).
5. **Reserva al aprobar.** La aprobación toma el monto de los pagos del estudiante, del más antiguo al más nuevo, y lo guarda como líneas
   pago-monto del reembolso. Desde ese momento el saldo de cada pago es su monto menos sus asignaciones menos sus líneas de reembolso
   aprobadas y no canceladas: aplicar saldo, transferir o reembolsar otra vez ya no lo ven. La base lo exige (INV-18 se extiende a las
   líneas de reembolso). La aprobación no escribe asiento ni toca la caja.
6. **Entrega** (decisión del propietario: «el cajero lo entrega»). Un reembolso aprobado se marca entregado una sola vez:
   - **Efectivo:** un cajero (`cashbox:create`) con su propia sesión abierta; se escribe en esa sesión un movimiento nuevo `refund_out`
     que resta del esperado (409 `cash-expected-negative` si el esperado quedaría negativo) y el asiento acredita la cuenta `CASH`.
   - **Transferencia:** quien tiene `payments:create` registra banco y referencia; el asiento acredita la cuenta `BANK`.
   - En los dos casos, asiento nuevo `REFUND` que debita la subcuenta por cobrar del estudiante por el monto, con fecha del día de la
     entrega en `America/Tegucigalpa`, en una transacción con bloqueo de la subcuenta (y de la sesión, si es efectivo).
7. **Cancelación.** Un reembolso aprobado y no entregado se cancela con `payments:approve` y motivo; sus líneas dejan de reservar.
8. **Reverso posterior.** El reverso de un pago con líneas de un reembolso aprobado, entregado o pendiente de entrega se rechaza (409
   `credit-refunded`).
9. **Idempotencia y auditoría**: `Idempotency-Key` en cada escritura; acciones `payments.credit.refund_requested`, `.refund_approved`,
   `.refund_rejected`, `.refund_cancelled`, `.refunded`, con hash del motivo.
10. **Fiscal**: sin documento fiscal (no hay facturas hasta F5). Supuesto pendiente de validar con la contabilidad, como en los cortes 3
    y 4. Tablas de solo inserción, RLS por institución.

## Endpoints (`/api/v1/payments`)

| Ruta | Permiso | Resultado |
|---|---|---|
| `POST /credit-refunds` con `Idempotency-Key`, cuerpo `{studentId, guardianId, method, amount, reason}` | `payments:void` | 201 pendiente |
| `GET /credit-refunds` (`studentId`, `status`, `page`, `size`) y `GET /credit-refunds/{id}` | `payments:read` | Estado derivado |
| `POST /credit-refunds/{id}/approve` y `/reject` (`{reason}`) con `Idempotency-Key` | `payments:approve` | 200 |
| `POST /credit-refunds/{id}/cancel` con `Idempotency-Key`, `{reason}` | `payments:approve` | 200 cancelado |
| `POST /credit-refunds/{id}/deliver-cash` con `Idempotency-Key` | `cashbox:create`, con sesión de caja propia abierta | 200 con su asiento |
| `POST /credit-refunds/{id}/deliver-transfer` con `Idempotency-Key`, `{bankName, reference}` | `payments:create` | 200 con su asiento |

## Pantallas

- En el estado de cuenta, junto al saldo a favor: «Reembolsar» con `payments:void`, con encargado, medio, monto y motivo.
- Reembolsos del estudiante con su estado (pendiente, aprobado, rechazado, vencido, cancelado, entregado); aprobar, rechazar y cancelar
  con `payments:approve` (sin aprobar ni rechazar para quien lo solicitó); «Marcar entregado» para el cajero con sesión abierta
  (efectivo) o con `payments:create` (transferencia). Estados de carga, vacío, error y éxito; textos en el catálogo `es-HN`.

## Casos límite

- Sin saldo, monto mayor que el saldo o saldo ya usado entre la solicitud y la aprobación: 422 `refund-exceeds-available`.
- Encargado sin vínculo vigente: 422 `not-a-guardian-of-student`.
- Entrega en efectivo sin sesión abierta propia: 409 `cash-session-not-open`; con poco efectivo: 409 `cash-expected-negative`.
- Entregar dos veces, aprobar un reembolso cancelado o cancelar uno entregado: 409 `credit-refund-already-decided`.
- Dos aprobaciones simultáneas, o una aprobación con una aplicación o transferencia de saldo: el bloqueo de la subcuenta las ordena.

## Criterio de aceptación

Un estudiante con L 500.00 a favor: se solicita reembolsar L 300.00 en efectivo a su encargado, otra persona aprueba y el saldo
disponible queda en L 200.00; un cajero con sesión abierta lo marca entregado: la sesión tiene un `refund_out` de L 300.00 y su
esperado baja en lo mismo, el libro tiene un asiento `REFUND` cuadrado por L 300.00 (débito a la subcuenta del estudiante, crédito a
caja) y la bitácora registra los tres pasos.

## Decisiones del propietario (2026-12-14)

- Medio: «Efectivo o transferencia (Recommended)».
- Roles: «Como los cortes 1 y 2 (Recommended)».
- Caja: «El cajero lo entrega (Recommended)».
- Destinatario: «Un encargado del estudiante (Recommended)».
- Cargos abiertos (2026-12-15, confirmado por la contabilidad): el saldo a favor se puede reembolsar aunque el estudiante tenga
  cargos abiertos. El saldo disponible sigue siendo lo no aplicado de sus pagos confirmados, como en los cortes 1 y 2.

## Lo que se construyó

### Backend y contrato (T1)

- **Migración V49** (`payments_credit_refund_request`, `_decision`, `_line`, `_cancellation` y `_delivery`): solo inserción, RLS forzada
  por institución, disparadores de solo inserción y de `TRUNCATE`, permisos como V46 a V48 (el portal no tiene ninguno). La base
  rechaza un registro escrito por otra cuenta que la de la sesión, una segunda decisión, cancelación o entrega sobre una solicitud, una
  clave repetida, una aprobación o rechazo de quien solicitó, una decisión fuera de las 72 horas y una entrega que no esté sellada
  ahora. La cancelación y la entrega de una misma solicitud se serializan con un bloqueo consultivo (las tablas son de solo inserción y
  no hay fila que bloquear), de modo que no pueden confirmarse las dos.
- **Reserva dentro de INV-18.** Cada línea (`payment_id`, monto) pertenece a una aprobación de la misma transacción, a un pago
  confirmado del estudiante de la solicitud y en su moneda, y la aprobación debe sumar al cierre exactamente el monto de la solicitud
  (disparador diferido; desde V50, 2026-12-15, también por cada línea insertada, para que adelantar la comprobación y agregar después
  otra línea no deje una aprobación que no cuadra). `payments_allocation_before_insert` se reemplaza: las asignaciones de un pago **más** las líneas de reembolsos
  aprobados y no cancelados nunca superan su monto, y la línea aplica la misma regla (se bloquea la subcuenta del estudiante antes de
  sumar, igual que la asignación). El saldo de un pago en los cortes 1, 2 y 3 es ahora monto menos asignaciones menos líneas vivas
  (`CreditSource.reserved`, leído por `JooqCreditApplicationRepository.creditSources`); sin reembolsos el cálculo no cambia.
- **Entrega.** La base exige que la entrega nombre el asiento `REFUND` publicado en la misma transacción (tipo, origen, solicitud,
  autor, día en `America/Tegucigalpa`) con exactamente dos movimientos: débito del monto a la subcuenta del estudiante y crédito a la
  cuenta `CASH` (efectivo) o `BANK` (transferencia) del mapa de cuentas de pagos. El efectivo exige además el movimiento `refund_out`
  del mismo monto en la sesión **abierta** del cajero que entrega; la transferencia exige banco y referencia y ninguna sesión. Un
  asiento `REFUND` o un movimiento `refund_out` que ninguna entrega nombre al cerrar la transacción se rechaza (disparadores diferidos).
- **Libro mayor y caja.** Tipo nuevo `REFUND` (enumeración, restricción de la base, `LedgerPostingApi.postRefund` con razón fija «Credit
  refunded: see payments_credit_refund») y tipo de movimiento `refund_out` (resta del esperado igual que un retiro, escribe el cajero de
  la sesión —no es la excepción de `payment_out`—, no se registra por las rutas de movimientos y el esperado nunca queda bajo cero).
  `cashbox` publica `CashRefunds.recordRefundOut` en su interfaz nombrada `api` (bloquea la sesión del cajero `FOR UPDATE`, la relee
  bajo el bloqueo y escribe el movimiento en la transacción de quien llama).
- **Encargado.** `guardians` publica `StudentSiblings.hasCurrentLink(guardianId, studentId)` en la interfaz nombrada `siblings`;
  `payments` no lee tablas de `guardians`. Se comprueba al solicitar y otra vez al aprobar.
- **Reverso posterior.** `payments_payment_status_guard` rechaza pasar a `reversed` un pago con líneas de un reembolso aprobado y no
  cancelado; `RequestPaymentReversal` y `DecidePaymentReversal` (este bajo el bloqueo de la subcuenta) responden 409 `credit-refunded`.
- **Dominio** (`CreditRefundRequest`, `CreditRefundDecision`, `CreditRefundCancellation`, `CreditRefundDelivery`, `CreditRefundLine`,
  `CreditRefundPlan`, `RefundReason`, `RefundStatus`, `RefundDecisionKind` y cinco excepciones): el estado se deriva (entregado, cancelado,
  aprobado o rechazado, vencido a las 72 horas exactas, pendiente) y un aprobado nunca vence mientras espera su entrega; el plan cubre
  exactamente el monto con los pagos del más antiguo al más nuevo y sin plan si lo disponible no alcanza.
- **Casos de uso**: `RequestCreditRefund` (no escribe en libro, pagos ni caja), `DecideCreditRefund` (aprobar reserva bajo el bloqueo de
  la subcuenta; rechazar exige motivo; cancelar con motivo libera la reserva), `DeliverCreditRefund` (`deliverCash` y
  `deliverTransfer`: bloquea la subcuenta, relee, escribe el `refund_out` cuando es efectivo, publica el `REFUND` y inserta la entrega,
  todo en una transacción) y `ViewCreditRefunds` (lista paginada en el servidor y detalle). Auditoría: `payments.credit.refund_requested`,
  `.refund_approved` (con el aprobador y los pagos reservados), `.refund_rejected`, `.refund_cancelled` y `.refunded` (con el asiento, la
  sesión y el movimiento, o la referencia enmascarada); los motivos solo aparecen como huella SHA-256 y longitud.
- **Endpoints** bajo `/api/v1/payments/credit-refunds`: `POST` (`payments:void`, 201), `GET` y `GET /{id}` (`payments:read`), `POST
  /{id}/approve`, `/reject` y `/cancel` (`payments:approve`; rechazar y cancelar con `{reason}`), `POST /{id}/deliver-cash`
  (`cashbox:create`) y `POST /{id}/deliver-transfer` con `{bankName, reference}` (`payments:create`). Códigos nuevos: `refund-exceeds-
  available` (422), `not-a-guardian-of-student` (422), `credit-refunded` (409), `credit-refund-already-decided` (409) y
  `credit-refund-not-approved` (409); se reutilizan `self-approval-forbidden`, `approval-expired`, `cash-session-not-open`,
  `cash-expected-negative`, `posting-accounts-incomplete` e `idempotency-payload-mismatch`.
- **Desviaciones de la nota.** (1) La entrega es **dos rutas** (`deliver-cash` y `deliver-transfer`) y no una: cada ruta declara su
  permiso (la lista de rutas con permiso admite un permiso por ruta) y el caso de uso rechaza con 400 `validation-failed` la ruta que no
  corresponde al medio pedido. (2) Se añade `credit-refund-not-approved` (409) para cancelar o entregar un reembolso que nadie aprobó
  todavía (pendiente o vencido), que no es «ya decidido». (3) El estado de cuenta puede mostrar líneas `REFUND`.
- **Pruebas**: unitarias del dominio (`CreditRefundPlanTest`, `CreditRefundRequestTest` y los casos de `CashSessionTest` para
  `refund_out`: cero, negativo, un centavo, todo el saldo, un centavo más, monedas distintas, orden por pagos, lo ya reservado, 72
  horas exactas); de integración `CreditRefundIT` (criterio de aceptación con las cifras de la fixture: pago de L 1,380.00 y cargos de
  L 880.00, reembolso de L 300.00 en efectivo, disponible L 200.00, `refund_out` de L 300.00 y esperado que baja en lo mismo, asiento
  `REFUND` cuadrado, bitácora; transferencia; autoaprobación, vencimiento, rechazo, cancelación, doble entrega, entrega sin sesión
  propia, `cash-expected-negative`, encargado sin vínculo antes y después de aprobar, claves, otra institución, RLS, solo inserción,
  carreras entre dos aprobaciones, una aprobación y una aplicación de saldo, una aprobación y la aprobación de una transferencia,
  una entrega y una cancelación, una entrega y el cierre de la sesión, y las reglas que la base repite) y `PaymentEndpointsIT` para las
  rutas y sus permisos. `ApplyCreditIT` y `CreditTransferIT` siguen verdes sin reembolsos y ven menos saldo con uno aprobado.
- **Contrato**: `apps/api/openapi/admin.openapi.json` regenerado (ocho operaciones nuevas, 159 en total; el portal no cambia); el campo
  `kind` de `StudentStatementLine` gana `REFUND` y el tipo de movimiento de caja `refund_out`. `packages/contracts` se regenera con orval
  (salida ignorada por Git).
- **Seguridad**: `docs/03-seguridad.md` §5.3 gana una nota fechada que reemplaza la lectura de la fila «Reembolso a un tercero».
- **Frontend:** construido en T2; ver «Pantallas (T2)».
- Supuestos pendientes de validar con la contabilidad: el reembolso no genera documento fiscal (no hay facturas hasta F5) y el saldo a
  favor no se reclasifica a un pasivo. Deshacer un reembolso ya entregado queda fuera de este corte.

### Pantallas (T2)

- **Dónde está.** En el estado de cuenta (`/charges/statement`), dentro de la sección del saldo a favor, para el estudiante elegido. La dirección
  guarda además la página de los reembolsos (`refundPage`), de modo que la vista se puede compartir. Como en el corte anterior, las pantallas viven
  en `features/charges` (una funcionalidad no importa a otra) y las operaciones, las claves de consulta y el contrato de las ocho rutas en
  `shared/api/payment-credit-refund-operations.ts` y `shared/query-keys/payment-credit-refund-keys.ts`. Las claves cuelgan del prefijo `payments`,
  así que cualquier escritura de pagos que invalide ese prefijo también vuelve a leer los reembolsos.
- **Acción «Reembolsar».** Junto a «Aplicar saldo a favor» y «Transferir a un hermano», solo con `payments:void`, para cada moneda con saldo a favor.
  Sin ese permiso no se dibuja la acción ni se piden los encargados.
- **Encargados.** La API de reembolsos no expone nombres, así que el diálogo lee los vínculos vigentes del estudiante con la operación que ya existía
  (`GET /api/v1/students/{id}/guardians`, permiso `guardians:read`), solo cuando el diálogo se abre. No se inventó ningún endpoint. Tiene sus tres estados:
  esqueleto con estado hablado mientras carga, mensaje con reintento si falla (por ejemplo, sin `guardians:read`: el texto dice que no tiene permiso) y
  aviso cuando el estudiante no tiene encargados vigentes. Si el vínculo no es vigente, el servidor responde 422 `not-a-guardian-of-student`.
- **Diálogo de solicitud.** Muestra el saldo a favor disponible con el componente de importes y pide el encargado, el medio (efectivo o transferencia
  bancaria), el monto (texto: solo dígitos y hasta dos decimales, validado con el esquema generado y la regla de caracteres compartida; el navegador
  no lo convierte en número ni lo compara con el saldo) y el motivo de 20 a 500 caracteres. Envía con `POST /credit-refunds` y una `Idempotency-Key`
  que pertenece a la intención: se repite igual mientras el resultado es desconocido y se renueva tras una negativa definitiva o si cambia lo que se
  envía. No se puede cerrar mientras envía, no hay actualización optimista y, al confirmar, se vuelven a leer los reembolsos y un mensaje se anuncia en
  una región en vivo.
- **Reembolsos.** Lista de los reembolsos del estudiante, el más reciente primero, paginada en el servidor (10 por página), con fecha, estudiante,
  medio, monto, estado (texto con punto como segundo portador; pendiente y aprobado en ámbar porque aún esperan algo), cuándo vence el pendiente, el
  motivo, el motivo del rechazo o de la cancelación, y la fecha y, en una transferencia, el banco y la referencia de la entrega. Estados de carga
  (esqueleto), vacío (con «Volver a consultar»), error (mensaje, código de seguimiento y reintento) y éxito.
- **Decisión, cancelación y entrega.** «Aprobar» y «Rechazar» aparecen solo con `payments:approve`, solo en una solicitud pendiente y nunca para quien la
  hizo (la interfaz solo oculta: el servidor responde 403 `self-approval-forbidden`). «Cancelar» aparece solo con `payments:approve` y solo en un reembolso
  aprobado, también para quien lo solicitó (la cancelación no tiene regla del solicitante) y pide un motivo de 20 a 500 caracteres. «Marcar entregado»
  aparece solo en un reembolso aprobado: para efectivo con `cashbox:create` (el servidor decide si hay una caja abierta propia y, si no, responde 409
  `cash-session-not-open`, que la pantalla dice con una instrucción) y para transferencia con `payments:create`, con banco (hasta 80 caracteres) y
  referencia (de 4 a 40); no se pide ni se guarda número de cuenta. Todos los diálogos repiten estudiante, medio, monto y motivo, y los que mueven dinero
  dicen lo que hacen. Aprobar y cancelar mueven la reserva del saldo, así que se vuelve a leer todo lo que cuelga de los pagos (saldo a favor,
  reembolsos, solicitudes); entregar mueve dinero, así que además se vuelven a leer los estados de cuenta, los cargos del estudiante y, en efectivo, la
  caja; rechazar solo cambia la solicitud. Los indicadores del tablero no tienen consulta propia todavía; cuando la tengan se invalidarán aquí.
- **Errores.** Texto propio para `refund-exceeds-available`, `not-a-guardian-of-student`, `credit-refunded`, `credit-refund-already-decided` y
  `credit-refund-not-approved` (`problem.*`), y para `self-approval-forbidden`, `approval-expired`, `cash-session-not-open` y `cash-expected-negative` en el
  reembolso (`charges.refund.errors.*`, porque el texto general habla de un pago o de una caja que no es la del cajero). `posting-accounts-incomplete` e
  `idempotency-payload-mismatch` usan el texto que ya existía. Todos conservan el código de seguimiento. Cuando la respuesta indica que la pantalla quedó
  desactualizada se vuelven a leer los datos de pagos. El reverso de un pago también muestra el texto de `credit-refunded`. La línea `REFUND` del estado
  de cuenta ya tenía su etiqueta.
- **API simulada** (`e2e/mock-api/payments-credit-refund-model.ts`, enganchada a `payments-model.ts`): modela las ocho operaciones con las reglas del
  backend que una prueba de recorrido necesita (solicitud pendiente sin efecto; `refund-exceeds-available` al solicitar y de nuevo al aprobar; el
  simulador no comprueba el vínculo del encargado, que es del backend; vencimiento a las 72 horas; autoaprobación; decisión repetida; aprobación que
  reserva el monto de los pagos del más antiguo al más nuevo, así que el saldo baja sin asiento; rechazo y cancelación con motivo, que la libera; entrega en
  efectivo que exige la caja abierta de la persona y escribe un movimiento `refund_out`; entrega por transferencia con banco y referencia; solo entonces la
  línea `REFUND` en el estado de cuenta; repetición idempotente y `idempotency-payload-mismatch`; lista paginada y filtrada en el servidor) y el preset
  `payments-credit-refund`: el de `payments-credit` más una solicitud de otra persona, de hace una hora, para devolver L 300.00 por transferencia y un
  reembolso de L 100.00 en efectivo que otra persona pidió y una tercera aprobó. Como el simulador inicia sesión con una sola cuenta, esas solicitudes
  están sembradas.
- **Pruebas.** De componente (los componentes de presentación con sus estados y el botón del panel), de contenedor con MSW sobre la ruta real (lectura del
  estudiante de la dirección, paginación en el servidor, estados de cada reembolso, solicitud con su clave, repetición de la misma clave y renovación,
  negativa por cada código, errores de campo de un 400, diálogo no descartable mientras envía, compuertas `payments:void`, `payments:approve`,
  `payments:create`, `cashbox:create` y `payments:read`, aprobación y rechazo ocultos para quien solicitó, cancelación para quien solicitó, entrega por
  método, encargados con carga, error y vacío, y la relectura de lo derivado), del modelo de validación, de la clasificación de errores, de las
  operaciones, del mapeo de códigos, del reverso y de la API simulada. Un recorrido `payments-credit-refund.e2e.ts` (solicitud, sin acción para aprobar
  la propia, aprobación de la de otra persona, entrega por transferencia, efectivo sin caja propia, cancelación y línea en el estado de cuenta) y diez
  entradas en la matriz de axe, en claro y en oscuro (`refund-ready`, `refund-request-dialog`, `refund-approve-dialog`, `refund-reject-dialog`,
  `refund-cancel-dialog`, `refund-deliver-cash-dialog`, `refund-deliver-transfer-dialog`, `refund-requested`, `refund-delivered`, `refund-empty`).
- **Fuera del alcance de este corte.** Un filtro por estado en la lista (el servidor lo admite; la pantalla muestra todos, el más reciente primero), el
  nombre del encargado en cada fila (la API de reembolsos solo devuelve su identificador), y los estados de error de los encargados y de la lista en la
  matriz de axe (comparten los fallos del preset con las demás lecturas; se prueban en componente y en contenedor).
