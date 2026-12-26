# Corte: anulación de facturas (invoicing)

Cuarto corte de F5 (`docs/09-roadmap-y-fases.md`, entregable 5, brecha B5). Rama `feat/invoicing-invoice-voids`.

> **Valores provisionales.** La guía `confia-sar-invoicing` pide no implementar la anulación sin la confirmación normativa.
> El propietario aprobó avanzar con los valores provisionales recomendados (2026-12-23). Todo lo marcado
> **PENDIENTE DE VALIDACIÓN** es provisional y **no se anula ninguna factura real hasta que el contador lo valide**
> (riesgo R02). Este corte **no mueve el libro mayor**.

## Objetivo

Dejar sin efecto una factura emitida por error, con motivo y con la autorización de una persona distinta de quien la emitió
y de quien lo pidió, sin borrarla ni editarla, y devolver el pago a un estado en que pueda facturarse de nuevo o reversarse.

## Fuera de alcance

Reporte de continuidad de correlativos y alerta de huecos (entregable 8), anulación de notas de crédito, anulación de una
factura con notas de crédito, plazo configurable por institución, PDF.

## Reglas (provisionales donde se indica)

- **Qué se anula.** Solo una factura `issued` sin notas de crédito, el mismo día calendario de Honduras en que se emitió.
  Fuera de ese plazo, o si ya tiene notas, la corrección es una nota de crédito. *Provisional: el plazo y que una factura
  pagada pueda anularse (`docs/04` §8 dice que una factura ya pagada se corrige con nota de crédito).*
- **Dos pasos.** Una solicitud con motivo y una decisión (aprobar o rechazar). Solicita el Cajero (`invoicing:request-void`)
  o Contabilidad y Super Administrador (`invoicing:void`). Decide Contabilidad o Super Administrador (`invoicing:void`),
  siempre una persona distinta de quien emitió la factura y de quien solicitó (`docs/03` §5.3). A lo sumo una solicitud
  pendiente por factura. La solicitud vence a las 72 horas; el plazo de anulación se comprueba al solicitar y al aprobar.
  `Idempotency-Key` obligatorio en las dos escrituras.
- **Motivo.** Un código de un catálogo provisional (datos del receptor incorrectos, pago registrado por error, factura
  emitida por error, otro) y un texto obligatorio de 20 a 500 caracteres. El texto vive solo en la solicitud; la bitácora
  guarda el código.
- **Factura.** Al aprobar pasa a `voided` y nunca se edita ni se borra (INV-25). El registro de la decisión es lo que
  justifica el estado y el hueco de su número: el número queda consumido y no se reutiliza (INV-26, INV-28).
- **Pago.** Una factura anulada deja de bloquear el pago: puede emitirse una factura nueva para él y puede reversarse.
- **Libro mayor.** Nada: la emisión no asentó nada (el impuesto se reconoció al devengar el cargo). Corrige `docs/02`
  (evento `FiscalDocumentVoided`) con una nota fechada.
- **Nota de crédito.** Una factura anulada no admite notas de crédito; la base de datos también lo rechaza.

## Bloqueos

Al aprobar, con READ COMMITTED y en este orden: la solicitud y la factura. Dos aprobaciones simultáneas de la misma
solicitud, o una aprobación contra una nota de crédito simultánea, dejan un solo resultado coherente.

## Endpoints

- `POST /api/v1/invoicing/invoices/{id}/void-requests` (solicitar).
- `POST /api/v1/invoicing/void-requests/{id}/approval` y `.../rejection` (decidir).
- `GET /api/v1/invoicing/void-requests` (bandeja, paginada en el servidor) y `GET /api/v1/invoicing/void-requests/{id}`.
- El detalle de la factura agrega su solicitud de anulación vigente o decidida.

## Pantallas

En el detalle de la factura, «Solicitar anulación» (motivo y texto) y, para quien decide, «Aprobar» o «Rechazar»; la
aprobación se confirma escribiendo `ANULAR`. Bandeja de solicitudes de anulación con su detalle, siguiendo el patrón de
la de reversos de pago. Textos en es-HN, AA y estados de carga, vacío, error y éxito.

## Casos límite

Aprobación por quien emitió o por quien solicitó; solicitud fuera del plazo o vencida; dos solicitudes pendientes de la
misma factura; aprobación simultánea con una nota de crédito; factura de otra institución; nueva factura del mismo pago
tras la anulación; reverso del pago tras la anulación; repetición con la misma `Idempotency-Key`.

## Criterio de aceptación

Una factura emitida hoy se anula en dos pasos por dos personas distintas de quien la emitió; queda `voided` con su motivo
y su decisión; su número no se reutiliza; el pago puede facturarse de nuevo o reversarse; cada paso queda en la bitácora.

## Modelo construido (T1: esquema y dominio)

Migración `V56__add_invoicing_invoice_voids.sql` y paquete `com.confia.invoicing.domain`. Todos los valores siguen siendo
provisionales (riesgo R02). Sin casos de uso, endpoints ni pantallas: son de T2 y T3.

**Tablas (solo inserción).** `invoicing_invoice_void_request` guarda la solicitud (factura, código y texto del motivo, quién y
cuándo, clave de idempotencia y su huella) e `invoicing_invoice_void_decision` guarda la decisión (`APPROVED` o `REJECTED`, quién y
cuándo, clave y huella, y la transacción de base de datos que la escribió). Ambas tienen seguridad por filas forzada por institución,
permiso de lectura e inserción para la aplicación y solo lectura para `confia_readonly`, que no ve el texto del motivo. La base
rechaza UPDATE, DELETE y TRUNCATE (también al dueño). El estado de la solicitud (pendiente, aprobada, rechazada, vencida) se
deriva de la decisión y del reloj; no se guarda.

**Qué rechaza la base de datos.**
- Solicitud: la escribe la cuenta de la sesión; la factura existe en la institución, está `issued`, no tiene notas de crédito y la
  solicitud cae en el mismo día calendario de Honduras que la emisión; no hay otra pendiente.
- Decisión: la escribe la cuenta de la sesión; quien decide no es quien emitió la factura ni quien solicitó; llega entre la
  solicitud y las 72 horas (inclusive). Una aprobación exige además factura `issued` sin notas y que el día de la decisión y el día
  de la transacción sean el día de emisión en Honduras. Un rechazo no tiene límite de día, solo las 72 horas.
- La factura pasa a `voided` solo con una decisión `APPROVED` de su propia solicitud escrita en la misma transacción (columna
  `posting_xid`, igual que V40 y V41). Una aprobación que no deja la factura `voided` al confirmar (restricción diferida) no se
  confirma. `credited -> voided` y `voided -> cualquiera` siguen rechazados, y las demás columnas siguen inmutables (INV-25).
- Una nota de crédito sobre una factura `voided` (brecha A6).
- El índice único de una factura por pago ahora excluye las facturas `voided`: un pago liberado admite una factura nueva, también
  dentro de la misma transacción; una factura `credited` sigue reteniendo el pago.

**Una solicitud pendiente por factura.** No se puede expresar con un índice único parcial, porque el vencimiento depende del reloj
y de otra fila. La guarda de la solicitud bloquea la fila de la factura (`FOR UPDATE`) y busca una solicitud de esa factura sin
decisión y de a lo sumo 72 horas (misma forma que el reverso de pagos, V46). Diferencia con V46: el límite es inclusivo, porque una
solicitud se puede decidir hasta la hora 72 y el dominio dice lo mismo. Como la solicitud solo cabe el día de la emisión, el
vencimiento de 72 horas solo importa hoy para la decisión; la comprobación queda lista por si el plazo pasa a ser configurable.

**Bloqueos.** Solicitud, decisión y nota de crédito bloquean únicamente la fila de la factura. Dos aprobaciones de una solicitud, o
una aprobación contra una nota de crédito, se turnan: la que espera lee el estado que dejó la otra y se rechaza, de modo que queda
un solo resultado coherente (verificado con transacciones simultáneas en ambos órdenes). La restricción única sobre la solicitud de
la decisión queda como respaldo.

**Dominio.** `InvoiceVoidRequest` (abrir, aprobar, rechazar, estado derivado, vencimiento), `InvoiceVoidDecision`,
`InvoiceVoidReason` (catálogo de cuatro códigos), `VoidableInvoice` (la factura tal como la carga el caso de uso) y
`FiscalCalendar.dayOf`. El tiempo entra como parámetro. Una excepción por rechazo, con código estable: `fiscal-document-already-voided`,
`invoice-has-credit-notes`, `invoice-void-window-closed`, `invoice-void-request-pending`, `invoice-void-reason-invalid`,
`invoice-void-issuer-cannot-decide`, `invoice-void-requester-cannot-decide`, `invoice-void-request-already-decided` e
`invoice-void-request-expired`. T2 les asigna el estado HTTP y el catálogo de mensajes.

**Desviaciones respecto de la nota de corte y razones.**
- El texto del motivo se valida en la base con longitud y los caracteres de control y de formato más comunes; el dominio rechaza
  las clases completas de Unicode `Cc`, `Cf` y `Cs`. La base es la segunda línea de defensa, no la única.
- Visibilidad del texto del motivo (decisión del propietario, 2026-12-25, ante la minimización de `docs/08`): lo recibe todo el que
  tiene `invoicing:read` (Super Administrador, Administrador, Contabilidad, Auditor y el Cajero solo en las solicitudes de sus propios
  pagos), los mismos que ya ven la factura con el nombre de su receptor. El formulario de solicitud pide no escribir datos personales
  del estudiante, y el reporte de continuidad de correlativos nunca muestra el texto.
- La solicitud se compara con el día de emisión solo con su propia hora (`requested_at`); la aprobación, con la hora de la decisión
  y con el reloj de la transacción, para que una decisión con fecha atrasada no rebase el límite.
- Rechazar una solicitud de una factura que ya se acreditó queda permitido: no cambia la factura.
- `FiscalDocument.status()` no se modificó: ese objeto solo se construye al emitir, siempre `ISSUED`. El estado actual de una
  factura lo lleva `VoidableInvoice`, que arma el caso de uso.

## Construido (T2: aplicación y API)

Casos de uso y rutas sobre el esquema y el dominio de T1. Sin migración nueva. Todos los valores siguen siendo provisionales
(riesgo R02). Sin pantallas: son de T3.

**Casos de uso** (`com.confia.invoicing.application`).
- `RequestInvoiceVoid` (solicitar), `DecideInvoiceVoid` (aprobar y rechazar) y `ViewInvoiceVoidRequests` (bandeja y detalle). El detalle de
  la factura (`ViewInvoices.get`) agrega su solicitud más reciente, decidida o no, en el campo opcional `voidRequest`; una factura sin
  solicitud responde igual que antes (sin el campo).
- Cada escritura corre en una sola transacción abierta por el componente transaccional, con `READ COMMITTED`, y usa `Idempotency-Key`
  obligatorio guardado en la solicitud o en la decisión con la huella de lo pedido (que incluye al actor): la misma clave y la misma
  petición devuelven el mismo resultado; la misma clave con otra petición se rechaza con `idempotency-payload-mismatch` (422). Una
  clave que pierde la carrera se resuelve como repetición, nunca como error interno.
- Orden de bloqueos, el de la nota: se lee la solicitud, se bloquea la fila de la factura (`FOR UPDATE`, la única que bloquean
  solicitud, decisión y nota de crédito) y bajo el bloqueo se vuelven a leer la clave, la solicitud, la decisión y las notas de crédito
  de la factura. Las reglas (mismo día de Honduras, sin notas, una pendiente, 72 horas, otra persona que quien emitió y que quien
  solicitó) son las del dominio de T1: la aplicación las invoca y no las repite.
- La aprobación inserta la decisión y mueve la factura a `voided` en la misma transacción (`FiscalDocumentRepository.markVoided`); no
  toca el libro mayor ni el número consumido. El rechazo solo inserta la decisión.
- El alcance es el de la lectura de pagos: un cajero solo ve, solicita y consulta lo que atañe a facturas de pagos que él registró; lo
  demás le es tan ausente como lo de otra institución (404).

**Reloj de la base de datos.** V56 confía en `requested_at` y `decided_at` que le da la aplicación (como V46). Se eligió que **la
aplicación lee `clock_timestamp()` de la base dentro de la misma transacción** (`InvoiceVoidRepository.databaseNow`, tras el bloqueo
de la factura) y usa ese instante para el dominio, para la fila y para la respuesta; los casos de uso ya no reciben un `Clock`. Razones:
(1) los disparadores de V56 y de V53 comparan el día y las 72 horas con `clock_timestamp()`, así que dominio y base miden con el mismo
reloj y un desfase de la máquina de la aplicación no puede dar un veredicto distinto; (2) una migración V57 que rechazara tiempos
lejanos al reloj de la base obligaría a reescribir las pruebas de esquema de T1, que fechan hacia atrás para ejercitar las 72 horas y
el límite del día, y a deshabilitar el disparador en cada una; (3) el riesgo que cubría la advertencia (un valor atrasado o adelantado
que alargue el plazo) lo cierra el origen del valor, y el propio dominio lo rechaza al comparar el tiempo con la solicitud. Queda
abierto, para quien lo decida, un respaldo en la base (V57) si algún día otro escritor distinto de esta aplicación inserta en estas
tablas.

**Rutas** (`/api/v1/invoicing`).
- `POST /invoices/{id}/void-requests`: `invoicing:request-void` **o** `invoicing:void` (cajero, Contabilidad y Super Administrador). La
  ruta admite una alternativa: `PermissionedEndpoint.anyOf` y `x-or-required-permissions` en el OpenAPI.
- `POST /void-requests/{id}/approval` y `/rejection`: `invoicing:void` (Contabilidad y Super Administrador), sin cuerpo.
- `GET /void-requests` (paginada en el servidor, tamaño máximo 200, orden por `requestedAt`, filtros `status` e `invoiceId`) y
  `GET /void-requests/{id}`: `invoicing:read`. El estado `EXPIRED` se deriva a las 72 horas sin decisión. El filtro `status` acepta solo
  `PENDING`, `APPROVED`, `REJECTED` o `EXPIRED`, en mayúsculas y exactos (sin minúsculas ni espacios): el patrón publicado en el OpenAPI
  está anclado (`^(PENDING|APPROVED|REJECTED|EXPIRED)$`) y un valor distinto responde 400 `validation-failed`, también desde el caso de uso
  (`InvalidInvoiceVoidValueException`, que ya no es un error de rango de CAI).
- Errores en Problem Details, con los nueve códigos de T1 más sus estados HTTP: `invoice-void-issuer-cannot-decide` y
  `invoice-void-requester-cannot-decide` (403); `fiscal-document-already-voided`, `invoice-has-credit-notes`,
  `invoice-void-window-closed`, `invoice-void-request-pending`, `invoice-void-request-already-decided` e
  `invoice-void-request-expired` (409); `invoice-void-reason-invalid` (422). Un rechazo de la base por la restricción de estado de la
  decisión (SQLSTATE 23514, `status_chk`) se traduce a `invoice-void-request-already-decided`, nunca a 500. Lo mismo ocurre si la base
  rechaza el paso de la factura a `voided` (disparador, SQLSTATE 23001) o si ese paso no cambia ninguna fila.

**Bitácora.** `invoicing.invoice-void.requested`, `.approved` y `.rejected`, sobre la factura, con el **código** del motivo y nunca su
texto; la aprobación y el rechazo registran a quien decide como aprobador.

**Pago liberado.** `InvoicedPaymentsAdapter.hasInvoice` y `JooqFiscalDocumentRepository.findByPayment` ignoran las facturas `voided`:
tras anular, el pago admite una factura nueva (con el número siguiente; el anulado no se reutiliza) y puede reversarse. Una factura
emitida o acreditada sigue bloqueando ambas cosas.

**Pruebas.** `InvoiceVoidUseCasesTest` (reglas con puertos en memoria), `InvoiceVoidIT` (base real: dos pasos, reloj de la base, libro
mayor intacto, bitácora, pago liberado, aislamiento por institución, carreras), `InvoiceVoidEndpointsIT` (proceso administrativo real:
permisos, `Idempotency-Key`, validación, 404, 409, bandeja, y la aprobación de una solicitud vencida y de una fuera del día de Honduras,
con los datos envejecidos como superusuario). `InvoiceVoidIT` prueba además el filtro de estado en SQL contra la base real (límite de
las 72 horas con `ge` y `lt`) y el rechazo de `markVoided`.

**Desviaciones respecto de la nota y razones.**
- La ruta de solicitud admite dos permisos (`request-void` o `void`), porque el Super Administrador y Contabilidad no tienen
  `request-void`: se añadió la alternativa en la declaración de rutas y en el decididor de permisos.
- Aprobar y rechazar no llevan cuerpo: la decisión no guarda motivo (V56 no tiene la columna), a diferencia del reverso de pagos.

## Construido (T3: pantallas)

Pantallas de `admin-web` sobre la API de T2. Sin cambios en el backend ni en el contrato. Todos los valores siguen siendo provisionales
(riesgo R02). Textos en `es-HN`, estados de carga, vacío, error y éxito, y la puerta de accesibilidad con estados nuevos en la matriz.

**Detalle de la factura** (`/invoicing/invoices/{id}`). Un panel «Anulación» muestra la última solicitud de la factura (estado, motivo, las
palabras de quien la pidió, quién y cuándo, hasta cuándo se puede decidir y la decisión) y, si la factura está anulada, que su número queda
consumido. Las acciones solo se ofrecen si aplican (la interfaz oculta; el servidor decide de nuevo):
- «Solicitar anulación» con `invoicing:request-void` **o** `invoicing:void`, sobre una factura `issued`, sin notas de crédito y sin solicitud
  pendiente. El formulario pide el motivo del catálogo (cuatro códigos) y un texto de 20 a 500 caracteres, que se valida con la misma regla del
  servidor (se cuenta por puntos de código, sin caracteres de control) y con el esquema generado `RequestInvoiceVoidRequest`. Una sola solicitud
  con su `Idempotency-Key`, que viaja igual mientras el resultado es desconocido (red caída, 5xx) y se renueva tras un no definitivo.
- «Aprobar» y «Rechazar» con `invoicing:void`, sobre una solicitud pendiente, a quien no la hizo ni emitió la factura (el servidor rechaza a ambos
  con 403 y el diálogo lo dice). Aprobar es un diálogo destructivo que exige escribir `ANULAR`; rechazar no pide motivo, porque la API no lo guarda.
- Una factura anulada muestra su estado y ya no ofrece nota de crédito.

**Bandeja** (`/invoicing/void-requests`, entrada «Anulaciones de factura» en el módulo de caja y pagos, con `invoicing:read`) y **detalle**
(`/invoicing/void-requests/{id}`), con el patrón de los reversos de pago: paginación, orden (`requestedAt`) y filtro de estado resueltos en el
servidor y guardados en la URL; estados de carga, vacío (con salida hacia los pagos a quien puede solicitar), error con reintento y 404 y 403 del detalle.

**Invalidación.** Solicitar y rechazar releen las facturas y las solicitudes. Aprobar relee además los pagos (su detalle busca la factura y ofrece el
reverso). Nada del libro mayor, porque la anulación no asienta nada. Sin actualización optimista.

**Códigos de problema.** Los nueve códigos de T1 y T2 con su texto: `fiscal-document-already-voided`, `invoice-has-credit-notes`,
`invoice-void-window-closed`, `invoice-void-request-pending`, `invoice-void-request-already-decided`, `invoice-void-request-expired`,
`invoice-void-reason-invalid`, `invoice-void-issuer-cannot-decide` e `invoice-void-requester-cannot-decide`. Los que dejan la pantalla
desactualizada (ya anulada, con notas, ya pendiente, ya decidida, vencida, inexistente) releen la factura y las solicitudes.

**Pruebas.** Unidad por componente (con el comentario de estados), `InvoiceVoids.test.tsx` (rutas, transporte y consulta reales con MSW: permisos y
estado de la factura, validación, una sola escritura con su clave, reintento con la misma clave, cada rechazo del servidor en el diálogo, invalidación,
bandeja con sus parámetros al servidor y detalle), simulador del e2e (`invoicing-invoice-voids-model.test.ts`), el recorrido
`invoicing-invoice-voids.e2e.ts` y once estados nuevos en la matriz de accesibilidad.

**Desviaciones respecto de la nota y razones.**
- La entrada de la bandeja se ubica en el módulo de caja y pagos (junto a los reversos), no en configuración, porque es una tarea operativa de quien decide.
- «Rechazar» no pide motivo: la decisión de T2 no guarda motivo.
- La interfaz no oculta «Solicitar anulación» fuera del día de emisión: el plazo lo decide el servidor (`invoice-void-window-closed`) y la pantalla lo dice.
- El detalle del pago lee las facturas del pago con la página más amplia que admite el servidor (200) y toma como vigente la primera que no está anulada. Tras
  anular, ofrece de nuevo «Emitir factura»; si el pago se volvió a facturar, «Ver factura» abre la factura vigente y nunca la anulada.
