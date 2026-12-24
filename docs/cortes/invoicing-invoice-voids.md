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
- La solicitud se compara con el día de emisión solo con su propia hora (`requested_at`); la aprobación, con la hora de la decisión
  y con el reloj de la transacción, para que una decisión con fecha atrasada no rebase el límite.
- Rechazar una solicitud de una factura que ya se acreditó queda permitido: no cambia la factura.
- `FiscalDocument.status()` no se modificó: ese objeto solo se construye al emitir, siempre `ISSUED`. El estado actual de una
  factura lo lleva `VoidableInvoice`, que arma el caso de uso.
