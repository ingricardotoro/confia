# Corte: transferir saldo a favor a un hermano (payments, corte 4)

Fase F4, entregable 8: «Saldos a favor y reembolsos: aplicar a deuda futura, transferir a un hermano o reembolsar, cada uno con su
asiento (brecha A6)». Segundo de los tres cortes del entregable (decisión del propietario, 2026-12-11). Sigue a
`payments-credit-apply` y reutiliza el flujo de solicitud y decisión de `payments-reversal`. Entrega: backend y contrato, luego
pantallas, en PR encadenados a `main`.

## Objetivo

Que el saldo a favor de un estudiante pague deuda de un hermano: una persona solicita la transferencia de un monto, otra la aprueba,
y al aprobar el monto sale del saldo a favor del estudiante origen con un asiento y se aplica de inmediato a los cargos abiertos del
hermano.

## Reglas e invariantes

1. **Hermano** (decisión del propietario): un estudiante distinto de la misma institución que comparte con el origen al menos un
   encargado con vínculo vigente (`guardians_guardian_student`, `valid_to` nulo). El módulo `guardians` publica la consulta; `payments`
   no lee sus tablas.
2. **Solicitud y aprobación** (decisión del propietario), como el reverso de pago: solicita `payments:void` con origen, hermano, monto
   y motivo de 20 a 500 caracteres; aprueba o rechaza `payments:approve`, siempre otra persona (403 `self-approval-forbidden`, en el
   caso de uso y por disparador). Rechazar exige motivo. Vence a las 72 horas, derivado al leer (409 `approval-expired`). Estado
   derivado de una tabla de decisiones de solo inserción. La solicitud pendiente no toca el libro ni los cargos.
3. **Monto parcial o total** (decisión del propietario): mayor que cero, en HNL, a escala de la moneda, y no mayor que el saldo a
   favor disponible del origen (regla 1 de `payments-credit-apply`).
4. **Destino: la deuda del hermano** (decisión del propietario): al aprobar, el monto se aplica de inmediato a los cargos abiertos del
   hermano, en el orden de `AllocationPlan`. El monto no puede superar lo que el hermano debe en la moneda; el hermano nunca queda
   con saldo a favor por una transferencia. Lo que no se transfiere sigue a favor del origen. Si al solicitar o al aprobar el saldo
   del origen o la deuda del hermano no alcanzan, 422 `transfer-exceeds-available`.
5. **Al aprobar**, en una transacción: bloqueo de las dos subcuentas (`lockStudentAccounts`, orden estudiante y moneda, ADR-0010),
   relectura de la solicitud, del vínculo de hermanos, del saldo del origen y de los cargos del hermano; los pagos del origen aportan
   del más antiguo al más nuevo (como `CreditApplicationPlan`) y crean filas de `payments_payment_allocation` del pago del origen al
   cargo del hermano; asiento nuevo `CREDIT_TRANSFER` que debita la subcuenta por cobrar del origen y acredita la del hermano por el
   monto (dos subcuentas en una transacción cuadrada, `docs/cortes/ledger-core.md`), con fecha del día en `America/Tegucigalpa`.
6. **Base de datos.** Una asignación de un pago a un cargo de otro estudiante solo se acepta si queda vinculada, en la misma
   transacción, a una transferencia aprobada entre esos dos estudiantes, y la transferencia debe sumar exactamente sus asignaciones al
   cierre de la transacción (como V47). Los límites de INV-17 e INV-18 no cambian. Tablas de solo inserción con RLS por institución.
7. **Reverso posterior.** El reverso de un pago con asignaciones vinculadas a una transferencia se rechaza (409
   `credit-transferred`), como ya anunciaba `payments-reversal` («un reverso cuyo saldo a favor ya se usó se rechaza» en lo que mueve
   el libro). Deshacer una transferencia queda fuera de este corte.
8. **Idempotencia y auditoría**: `Idempotency-Key` en solicitar y decidir; acciones `payments.credit.transfer_requested`,
   `.transferred`, `.transfer_rejected`, con hash del motivo y los pares pago-cargo-monto al aprobar.
9. **Fiscal**: sin documento fiscal (no hay facturas hasta F5). Supuesto pendiente de validar con la contabilidad, como en el corte 3.

## Endpoints (`/api/v1/payments`)

| Ruta | Permiso | Resultado |
|---|---|---|
| `GET /credit-transfers/siblings?studentId=` | `payments:read` | Hermanos con lo que deben por moneda |
| `POST /credit-transfers` con `Idempotency-Key`, cuerpo `{fromStudentId, toStudentId, amount, reason}` | `payments:void` | 201 con la solicitud pendiente |
| `GET /credit-transfers` (`studentId`, `status`, `page`, `size`) y `GET /credit-transfers/{id}` | `payments:read` | Solicitudes con estado derivado |
| `POST /credit-transfers/{id}/approve` con `Idempotency-Key` | `payments:approve` | 200 con la transferencia, su asiento y sus pares |
| `POST /credit-transfers/{id}/reject` con `Idempotency-Key`, cuerpo `{reason}` | `payments:approve` | 200 con la solicitud rechazada |

## Pantallas

- En el estado de cuenta, junto al saldo a favor: «Transferir a un hermano» con `payments:void`, cuando hay saldo a favor y algún
  hermano debe. Diálogo con el hermano, el monto, el motivo y lo que el servidor dice que el hermano debe.
- Solicitudes de transferencia del estudiante con su estado; aprobar o rechazar con `payments:approve` (sin el botón para quien la
  solicitó). Estados de carga, vacío, error y éxito; textos en el catálogo `es-HN`.

## Casos límite

- Hermano sin deuda, origen sin saldo, monto mayor que cualquiera de los dos: 422 `transfer-exceeds-available`.
- Destino que no es hermano, el mismo estudiante u otra institución: 422 `not-a-sibling` (otra institución, 404).
- El vínculo del encargado termina, el saldo se usa o un cargo se anula entre la solicitud y la aprobación: todo se vuelve a
  comprobar bajo el bloqueo.
- Dos aprobaciones simultáneas, o una aprobación con una aplicación de saldo del corte 3: el bloqueo las ordena.

## Criterio de aceptación

Un estudiante con L 500.00 a favor y un hermano con un cargo abierto de L 800.00: se solicita transferir L 300.00, otra persona
aprueba; el cargo del hermano queda con L 500.00 pendientes, el origen con L 200.00 a favor, el libro tiene un asiento
`CREDIT_TRANSFER` cuadrado por L 300.00 entre las dos subcuentas y la bitácora registra la solicitud y la aprobación.

## Decisiones del propietario (2026-12-13)

- Hermano: «Comparten encargado (Recommended)».
- Control: «Solicitud y aprobación (Recommended)».
- Monto: «Parcial o total (Recommended)».
- Destino: «Se aplica a su deuda (Recommended)».

## Lo que se construyó

### Backend y contrato (T1)

- **Migración V48** (`payments_credit_transfer_request`, `payments_credit_transfer_decision` y `payments_credit_transfer_line`): solo
  inserción, RLS forzada por institución, disparadores de solo inserción y de `TRUNCATE`, permisos como V46 y V47. La base rechaza una
  solicitud o una decisión escrita por otra cuenta que la de la sesión, una solicitud con el mismo estudiante dos veces, una segunda
  decisión sobre una solicitud, una clave repetida, una aprobación o rechazo de quien solicitó, una decisión fuera de las 72 horas, y una
  aprobación que no nombre el asiento `CREDIT_TRANSFER` publicado en la misma transacción con exactamente dos movimientos (débito al
  origen y crédito al hermano, por el monto de la solicitud, con fecha del día en `America/Tegucigalpa`). El asiento `CREDIT_TRANSFER`
  que ninguna aprobación nombre al cerrar la transacción se rechaza (disparador diferido): el saldo de un estudiante no pasa a otro sin
  una segunda persona. El vínculo de cada asignación creada con su aprobación exige que la asignación y la aprobación sean de la misma
  transacción (como V47), de un pago del origen a un cargo del hermano en la moneda de la solicitud, y la aprobación debe sumar al
  cierre exactamente sus asignaciones vinculadas. Desde V50 (2026-12-15) esa suma se comprueba también por cada línea insertada: el
  hueco señalado por la verificación (adelantar la comprobación con `SET CONSTRAINTS ... IMMEDIATE` y agregar después otra línea) queda
  cerrado, igual que en V47 y V49.
- **Relajación acotada de la asignación.** `payments_allocation_before_insert` se reemplaza: un pago solo se asigna a un cargo de otro
  estudiante si esa misma transacción aprobó una transferencia entre exactamente esos dos estudiantes y en esa moneda, y un disparador
  diferido sobre `payments_payment_allocation` exige que esa asignación quede vinculada a la aprobación al cierre. Sin transferencia
  aprobada, un pago sigue pagando solo cargos de su propio estudiante. Los límites de INV-17 e INV-18 no cambian. Se bloquean las
  subcuentas de los dos estudiantes en orden de estudiante antes de sumar.
- **Reverso posterior.** `payments_payment_status_guard` rechaza pasar un pago a `reversed` mientras una asignación suya esté vinculada a
  una transferencia. Los casos de uso de reverso (`RequestPaymentReversal` y `DecidePaymentReversal`, este bajo el bloqueo de la
  subcuenta) responden 409 `credit-transferred` antes de llegar a la base.
- **Libro mayor.** Tipo nuevo `CREDIT_TRANSFER` (enumeración, restricción de la base y documentación del puerto del estado de cuenta) y
  `LedgerPostingApi.postCreditTransfer`, que valida y publica dentro de la transacción de quien llama, igual que `postPayment`. El
  asiento lleva una razón fija («Credit transferred: see payments_credit_transfer»); el texto escrito por la persona nunca llega al libro.
- **Hermanos.** `guardians` publica la interfaz nombrada `application.siblings` (`StudentSiblings.siblingsOf` y `areSiblings`), con el
  adaptador jOOQ `JooqStudentSiblings` sobre `guardians_guardian_student` (dos vínculos vigentes al mismo encargado, estudiantes
  distintos, misma institución). `payments` no lee tablas de `guardians`.
- **Dominio** (`CreditTransferRequest`, `CreditTransferDecision`, `CreditTransferPlan`, `TransferReason`, `TransferStatus`,
  `TransferDecisionKind` y las excepciones `TransferExceedsAvailableException`, `NotASiblingException`, `CreditTransferredException`
  y `CreditTransferAlreadyDecidedException`): el monto es positivo, en HNL y con dos decimales como máximo; el plan cubre exactamente el
  monto pedido, con los pagos del origen del más antiguo al más nuevo y los cargos del hermano en el orden de `AllocationPlan`, y no hay
  plan si el saldo a favor del origen, lo que debe el hermano o lo que los pares pago-cargo aún permiten no alcanza. `CreditSource`
  y `OpenCharge` ganan el orden compartido y la suma de lo pendiente, y `CreditApplicationPlan` los usa en lugar de duplicarlos.
- **Casos de uso**: `ViewCreditSiblings` (hermanos con lo que deben por moneda), `RequestCreditTransfer` (no escribe en el libro ni en las
  asignaciones; comprueba estudiantes, hermandad y alcance con una lectura sin bloqueo), `DecideCreditTransfer` (la aprobación bloquea
  las dos subcuentas con `lockStudentAccounts`, relee clave, estudiantes, vínculo, saldo y cargos bajo el bloqueo, publica el asiento,
  inserta la decisión, las asignaciones y sus vínculos, y audita, todo en una transacción; el rechazo exige motivo y no toca nada) y
  `ViewCreditTransfers` (lista paginada en el servidor y detalle, con estado derivado). Auditoría: `payments.credit.transfer_requested`,
  `payments.credit.transferred` (con el aprobador, el asiento y los pares pago-cargo-monto) y `payments.credit.transfer_rejected`; el
  motivo solo aparece como huella SHA-256 y longitud.
- **Endpoints** bajo `/api/v1/payments/credit-transfers`: `GET /siblings?studentId=` (`payments:read`), `POST` (`payments:void`, 201),
  `GET` y `GET /{id}` (`payments:read`, el filtro `studentId` incluye al que da y al que recibe), `POST /{id}/approve` y `POST
  /{id}/reject` (`payments:approve`). Códigos de problema nuevos: `transfer-exceeds-available` (422), `not-a-sibling` (422),
  `credit-transferred` (409) y `credit-transfer-already-decided` (409); se reutilizan `self-approval-forbidden`, `approval-expired` e
  `idempotency-payload-mismatch`.
- **Pruebas**: unitarias del dominio (`CreditTransferPlanTest`, `CreditTransferRequestTest`: cero, negativo, un centavo, más que el saldo,
  más que la deuda, monedas distintas, orden, par ya usado, 72 horas exactas); de integración `CreditTransferIT` (criterio de aceptación
  con las cifras de la fixture: pago de L 1,380.00 y cargos de L 880.00, transferencia de L 300.00, el hermano queda con L 580.00 pendientes
  y el origen con L 200.00 a favor, asiento `CREDIT_TRANSFER` cuadrado entre las dos subcuentas y bitácora con la solicitud y la
  aprobación; autoaprobación, vencimiento, no hermano, otra institución, monto excedido, vínculo terminado, saldo usado, deuda pagada y cargo
  anulado entre la solicitud y la aprobación, clave permanente, dos aprobaciones simultáneas, dos transferencias que juntas exceden el saldo,
  una aprobación junto con una aplicación de saldo del corte 3, RLS, solo inserción y las reglas de la base, y el reverso rechazado
  antes y después de la transferencia) y de los endpoints en `PaymentEndpointsIT`.
- **Contrato**: `apps/api/openapi/admin.openapi.json` regenerado (seis operaciones nuevas, 151 en total; el portal no cambia);
  `packages/contracts` regenerado con orval y sin cambios que comprometer (es salida generada); el tipado de `admin-web` pasa.
- **Pendiente para el frontend (T2):** el estado de cuenta puede ahora mostrar líneas de tipo `CREDIT_TRANSFER`; el campo `kind` de
  `StudentStatementLine` (`charges/web/StatementResponse`) y la etiqueta de `admin.json` deben incluir el valor nuevo.
- Supuestos pendientes de validar con la contabilidad: como en el corte 3, el saldo a favor no se reclasifica a un pasivo, y la
  transferencia no genera documento fiscal (no hay facturas hasta F5). Deshacer una transferencia queda fuera de este corte.

### Pantallas (T2)

- **Dónde está.** En el estado de cuenta (`/charges/statement`), dentro de la sección del saldo a favor, para el estudiante elegido. La dirección
  guarda además la página de las solicitudes (`transferPage`), de modo que la vista se puede compartir. Como en el corte anterior, las
  pantallas viven en `features/charges` (una funcionalidad no importa a otra) y las operaciones, las claves de consulta y el contrato de las
  seis rutas en `shared/api/payment-credit-transfer-operations.ts` y `shared/query-keys/payment-credit-transfer-keys.ts`. Las claves cuelgan del
  prefijo `payments`, así que cualquier escritura de pagos que invalide ese prefijo también vuelve a leer hermanos y solicitudes.
- **Acción «Transferir a un hermano».** Junto a «Aplicar saldo a favor», solo con `payments:void` y solo para una moneda en la que el servidor dice
  que algún hermano debe (la lista de hermanos trae únicamente las monedas con deuda). Se ofrece aunque el estudiante no tenga cargos abiertos,
  porque la transferencia paga los cargos del hermano. Sin `payments:void` no se piden los hermanos ni se dibuja la acción.
- **Diálogo de solicitud.** Muestra el saldo a favor disponible y, al elegir al hermano, lo que el servidor dice que debe, ambos con el componente de
  importes. Pide el hermano, el monto (texto: solo dígitos y hasta dos decimales, validado con el esquema generado y la regla de caracteres
  compartida; el navegador no lo convierte en número ni lo compara con el saldo ni con la deuda) y el motivo de 20 a 500 caracteres. Envía con
  `POST /credit-transfers` y una `Idempotency-Key` que pertenece a la intención: se repite igual mientras el resultado es desconocido (red caída,
  respuesta sin sentido, error 500) y se renueva tras una negativa definitiva o si cambia lo que se envía. No se puede cerrar mientras envía, no hay
  actualización optimista y, al confirmar, se vuelven a leer las solicitudes y un mensaje se anuncia en una región en vivo.
- **Solicitudes.** Lista de las transferencias que el estudiante da o recibe, la más reciente primero, paginada en el servidor (10 por página), con
  fecha, par de estudiantes, monto, estado (texto con punto como segundo portador), cuándo vence la pendiente, el motivo, el motivo del rechazo y los
  cargos que pagó una aprobada. Estados de carga (esqueleto), vacío (con «Volver a consultar»), error (mensaje, código de seguimiento y reintento) y
  éxito.
- **Decisión.** «Aprobar» y «Rechazar» aparecen solo con `payments:approve`, solo en una solicitud pendiente y nunca para quien la hizo (la interfaz
  solo oculta: el servidor responde 403 `self-approval-forbidden` en el caso de uso y en el disparador). El diálogo de aprobación repite quién da,
  quién recibe, el monto y el motivo, y dice lo que hace (el monto sale del saldo a favor, queda en el libro mayor y se aplica de inmediato a los
  cargos del hermano). El de rechazo pide el motivo de 20 a 500 caracteres. Ambos envían con su `Idempotency-Key` de la intención (renovada tras una
  negativa definitiva). Tras aprobar, que mueve dinero, se vuelve a leer todo lo que cuelga de los pagos (saldo a favor de ambos estudiantes,
  hermanos, solicitudes, asignaciones), los estados de cuenta y los cargos del estudiante; tras rechazar solo las solicitudes. Los indicadores del
  tablero no tienen consulta propia todavía; cuando la tengan se invalidarán aquí.
- **Errores.** Texto propio para `transfer-exceeds-available`, `not-a-sibling`, `credit-transferred` y `credit-transfer-already-decided`
  (`problem.*`), y para `self-approval-forbidden` y `approval-expired` en la transferencia (`charges.transfer.errors.*`, porque el texto general habla de
  un pago o de un cargo). `idempotency-payload-mismatch` usa el texto que ya existía. Todos conservan el código de seguimiento. Cuando la respuesta
  indica que la pantalla quedó desactualizada (ya decidida, vencida, monto que ya no alcanza, no es hermano, no existe) se vuelven a leer los datos de
  pagos. El reverso de un pago también muestra el texto de `credit-transferred`. La línea `CREDIT_TRANSFER` del estado de cuenta tiene su etiqueta
  («Transferencia de saldo a favor»).
- **API simulada** (`e2e/mock-api/payments-credit-transfer-model.ts`, enganchada a `payments-model.ts`): modela las seis operaciones con las reglas
  del backend que una prueba de recorrido necesita (hermanos = estudiantes del registro con el mismo apellido, porque el simulador no tiene encargados;
  solicitud pendiente sin efecto; `not-a-sibling`; `transfer-exceeds-available` al solicitar y de nuevo al aprobar; vencimiento a las 72 horas;
  autoaprobación; decisión repetida; aprobación que reparte los pagos del origen, del más antiguo al más nuevo, sobre los cargos abiertos del hermano y
  deja la línea `CREDIT_TRANSFER` en los dos estados de cuenta; rechazo con motivo; repetición idempotente y `idempotency-payload-mismatch`; lista
  paginada y filtrada en el servidor) y el preset `payments-credit-transfer`: el de `payments-credit` más una solicitud de otra persona, de hace una
  hora, para mover L 300.00 al hermano. Como el simulador inicia sesión con una sola cuenta, la solicitud de otra persona está sembrada.
- **Pruebas.** De componente (los cuatro componentes de presentación con sus estados y el botón del panel), de contenedor con MSW sobre la ruta real
  (lectura del estudiante de la dirección, paginación en el servidor, solicitud con su clave, repetición de la misma clave y renovación, negativa por
  cada código, errores de campo de un 400, diálogo no descartable mientras envía, compuertas `payments:void`, `payments:approve` y `payments:read`,
  sin acción cuando ningún hermano debe, aprobación oculta para quien solicitó, aprobación y rechazo con la relectura de lo derivado, vacío y error con
  reintento), del modelo de validación, de la clasificación de errores, de las operaciones, del mapeo de códigos y de la API simulada. Un recorrido
  `payments-credit-transfer.e2e.ts` (solicitud, sin acción sobre la propia, aprobación de la de otra persona, saldo que baja y línea en el estado de
  cuenta del hermano) y siete entradas en la matriz de axe, en claro y en oscuro (`transfer-ready`, `transfer-request-dialog`,
  `transfer-approve-dialog`, `transfer-reject-dialog`, `transfer-requested`, `transfer-approved`, `transfer-empty`).
- **Fuera del alcance de este corte.** Un filtro por estado en la lista (el servidor lo admite; la pantalla muestra todas, la más reciente primero), una
  vista previa de los cargos que pagaría la transferencia (se calcularía en el navegador; no existe: el servidor decide al aprobar y la solicitud
  pendiente aún no tiene pares) y el estado de error de los hermanos en la matriz de axe (comparte los fallos del preset con las demás lecturas; se
  prueba en componente y en contenedor).
