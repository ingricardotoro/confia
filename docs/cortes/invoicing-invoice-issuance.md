# Corte: emisión de factura y asignación de correlativos (invoicing)

Segundo corte de F5 (`docs/09-roadmap-y-fases.md`, entregables 2, 3 y 4). Rama `feat/invoicing-invoice-issuance`.

> **Valores provisionales.** Como en el corte de rangos CAI, el propietario decidió avanzar sin la validación del contador
> (2026-12-21: «vamos con la opcion 2, junto con la emision de factura»). Todo lo marcado **PENDIENTE DE VALIDACIÓN** en
> `docs/04-cumplimiento-fiscal-sar.md` se trata como provisional y **no se emite ningún documento fiscal real hasta
> validarlo** (riesgo R02).

## Objetivo

Emitir la factura de un pago confirmado: asignar el siguiente correlativo del rango CAI activo sin colisiones ni reutilización,
guardar un documento fiscal inmutable con receptor, líneas, impuesto y totales, y verlo en el panel.

## Decisiones del propietario (2026-12-21)

- **Emisión manual.** Una acción «Emitir factura» en el detalle de un pago confirmado; no hay emisión automática en este corte.
- **Un pago facturado no se reversa.** Mientras no existan la anulación y la nota de crédito, el reverso de un pago con factura
  se rechaza con un mensaje que lo explica (la nota de `payments-reversal` ya lo anticipaba).

## Fuera de alcance

Anulación, notas de crédito, reporte de continuidad, libro de ventas, PDF fiscal y su archivado (cortes siguientes), emisión
automática, entidad `IssuancePoint` (el establecimiento y el punto de emisión siguen siendo códigos del rango), umbrales
configurables y bloqueo previo al agotamiento, facturación por cargo, de anticipos o de aplicación de saldo a favor.

## Reglas (`docs/04` §3 a §9; INV-25 a INV-28 e INV-30 de `docs/02` §5; `docs/01` y ADR-0010)

- **Correlativo.** Dentro de una transacción `READ COMMITTED` (decisión del propietario, 2026-12-21; ver la nota fechada de ADR-0010) se
  bloquea la fila del pago y después la del rango (`SELECT ... FOR UPDATE`), se lee `current_number` ya con el bloqueo, se toma `current_number + 1` y se guarda el documento. Nunca `MAX(...) + 1` ni una secuencia de
  PostgreSQL: si la transacción se revierte, el número no se consume y no queda hueco. Único por rango y número (INV-26).
- **Rechazos explícitos (INV-27, `docs/04` §4.5).** Sin rango `active` del tipo factura para el establecimiento y punto de
  emisión elegidos, número siguiente mayor que `range_to`, o hoy en Honduras posterior a la fecha límite: se rechaza con un
  mensaje propio, nunca un error genérico. Al tomar el último número el rango pasa a `exhausted`.
- **Qué se factura.** Solo un pago `confirmed`, y a lo sumo una factura por pago. Exige `invoicing:create` (Caja, Contabilidad
  y Super Administrador) y `Idempotency-Key`. Emitir no mueve el libro mayor: el impuesto ya se registró al devengar el cargo.
- **Documento inmutable (INV-25).** Sin actualización ni borrado de su contenido (la base lo rechaza), con una huella SHA-256
  de su contenido estructurado guardada al emitir. Los totales cuadran exactamente con las líneas (INV-30).
- **Número.** `EEE-PPP-TT-CCCCCCCC` en columnas separadas copiadas del rango; el código `TT` del tipo factura y las longitudes
  son **provisionales**.
- **Emisor.** Nombre, RTN y dirección de la institución; CAI, rango autorizado y fecha límite del rango.
- **Receptor (provisional).** El encargado del pago (nombre; RTN si está registrado). Si el pago no tiene encargado, el
  responsable de facturación del estudiante. Sin RTN el receptor queda sin identificación fiscal; si eso basta («consumidor
  final») y desde qué monto el RTN es obligatorio está **pendiente** con el contador.
- **Líneas (provisional).** Una por cargo aplicado en el pago: concepto y período, cantidad 1, importe aplicado. Si el cargo
  es gravado, el impuesto de la línea es la parte proporcional del impuesto del cargo al importe aplicado, redondeada a dos
  decimales con `HALF_UP`; el descuento se prorratea igual. Esta regla de prorrateo en pagos parciales está **pendiente**.
- **Leyendas obligatorias:** **pendientes**; el documento reserva su lugar y no inventa textos.
- **Reverso.** `RequestPaymentReversal` rechaza un pago con factura emitida.

## Modelo construido (T1: esquema y dominio)

Migración `V52__create_invoicing_fiscal_document.sql` y el paquete `invoicing.domain`. Todo lo **PENDIENTE DE VALIDACIÓN** sigue
marcado como provisional en el código y en la migración.

**`invoicing_fiscal_document`** (clave `(institution_id, id)`, RLS forzada, solo `INSERT` y `SELECT` para la aplicación):
rango CAI (`cai_range_id`, clave foránea al rango), número en columnas separadas copiadas del rango (`establishment_code`,
`emission_point_code`, `type_code` provisional `01`, `sequence_number`), lo autorizado tal como se emitió (`cai`,
`authorized_from`, `authorized_to`, `issuance_deadline`), `issued_at`, emisor (`issuer_name`, `issuer_rtn`, `issuer_address`),
receptor (`receiver_name`, `receiver_rtn_encrypted`), `subtotal`, `discount_total`, `tax_total`, `grand_total` (`NUMERIC(14,4)`,
múltiplos de la unidad menor) y `currency`, `status` (`issued`; `voided` y `credited` reservados), `payment_id`,
`content_hash` (SHA-256 en hexadecimal), `issued_by`, `request_key` y `request_hash` (la `Idempotency-Key`, permanente, como en
`payments_payment`).

**`invoicing_fiscal_document_line`**: `line_number`, `charge_id`, `description`, `quantity`, `unit_price`, `discount_amount`,
`tax_rate_percent` (nulo si la línea es exenta), `tax_amount`, `line_total`, `currency` (la clave foránea incluye la moneda, así
que una línea no puede estar en otra moneda que su documento). Identidad de la línea: `cantidad × precio unitario − descuento +
impuesto = total de la línea`; el precio unitario es el precio antes del descuento y sin impuesto.

**Restricciones que sostienen los invariantes**
- INV-26: único `(institución, rango, correlativo)`.
- INV-27: un disparador de inserción lee el rango y rechaza un documento cuyo CAI, tipo, códigos, números autorizados o fecha
  límite no sean los del rango, un rango que no esté `active` ni `exhausted`, un correlativo que no sea el contador del rango
  (el contador se mueve **primero**, en la misma transacción, con la fila del rango bloqueada), un correlativo que deje un hueco
  respecto al anterior del rango, y una emisión posterior al día de la fecha límite en Honduras (tanto el `issued_at` declarado como el día de la propia transacción).
- INV-25: ambas tablas son de solo inserción. `DELETE` y `TRUNCATE` se rechazan siempre (también al dueño del esquema); una
  línea nunca se actualiza; del documento solo puede avanzar `status` (`issued` → `voided` | `credited`), y la aplicación no
  tiene ese permiso todavía.
- El contador solo se mueve en la misma transacción que su documento: el caso de uso toma el número, actualiza el contador e inserta el documento juntos, y un contador movido sin su documento bloquearía el rango (la base lo rechaza en la siguiente inserción).
- INV-30: un disparador de restricción diferido (en el documento y en cada línea) comprueba al confirmar que los totales son
  las sumas exactas de las líneas y que hay al menos una; una línea añadida después lo rompe porque toda línea es mayor que cero.
- Un solo pago por factura (índice único parcial sobre `payment_id` para el tipo `invoice`) y una sola `request_key` por documento.
- El RTN del receptor se guarda **solo cifrado por columna** (formato `v1:…` de `ColumnEncryptionService`, como el RTN del
  encargado) y el rol de solo lectura no ve esa columna; la huella cubre el RTN en claro, así que se verifica tras descifrar.
- `payment_id` y `charge_id` son referencias sin clave foránea a las tablas de pagos y cargos: el caso de uso las valida por la
  API pública de esos módulos y el documento queda como una instantánea autónoma.
- La aplicación recibe `UPDATE (current_number)` sobre `invoicing_cai_range`; el disparador de V51 sigue impidiendo retroceder el
  contador y el rango pasa a `exhausted` junto con el último número, y un rango `exhausted` solo emite el documento del último número (`range_to`).

**Dominio.** `CaiRange.allocate(hoy, ahora)` devuelve `CaiRangeAllocation(número, rango actualizado)` o rechaza con
`CaiRangeNotActiveException`, `CaiRangeExhaustedException` o `CaiRangeDeadlinePassedException` (el día de la fecha límite es
válido; el estado se revisa antes que el final del rango y este antes que la fecha). `FiscalDocumentNumber` da el formato
`EEE-PPP-TT-CCCCCCCC` (códigos rellenados con ceros a tres caracteres y correlativo a ocho dígitos, sin truncar: **provisional**).
`InvoiceSourceLine` → `FiscalDocumentLine` prorratea el impuesto y el descuento del cargo al importe aplicado y redondea **una
sola vez** a dos decimales `HALF_UP` desde el cociente exacto; los totales de `FiscalDocument` son las sumas exactas de las
líneas y el total general es lo pagado. `FiscalDocument.canonicalContent()` es un texto canónico de orden fijo (una línea `nombre=longitud:valor` por campo, no JSON); su SHA-256 se calcula fuera del dominio con el puerto `ContentHasher` (`application`), implementado en `infrastructure` con `Digests.sha256`. `CaiRangeAllocation` solo puede construirla `CaiRange.allocate`.

## Construido (backend, T2)

Caso de uso `IssueInvoice` y `ViewInvoices` en `invoicing.application`, las tres rutas de `/api/v1/invoicing/invoices` y el bloqueo del
reverso. Todo lo **PENDIENTE DE VALIDACIÓN** sigue marcado como provisional.

- **Emisión (`POST /api/v1/invoicing/invoices`, `invoicing:create`; cuerpo `paymentId`, `establishmentCode`, `emissionPointCode`;
  `Idempotency-Key` obligatoria → `201`).** Una transacción `READ COMMITTED` de `TransactionRunner` (decisión del propietario, 2026-12-21; orden de bloqueos fijo: pago y después rango): se busca la
  clave (réplica), se lee el pago y se **bloquea su fila** (la misma que bloquea el reverso), se vuelve a leer la clave y se rechaza el
  pago que ya tiene factura con otra clave, que no está `confirmed` o que no se aplicó a ningún cargo; se leen líneas, receptor y emisor
  por la API pública de los otros módulos; se **bloquea la fila del rango activo** del punto (`FOR UPDATE`; si no hay activo, el último
  agotado, para decir «sin números»), `CaiRange.allocate` con el día de Honduras, se **escribe primero el contador** (número, estado,
  versión) y después el documento con sus líneas, el hash (`ContentHasher`) y el RTN cifrado; una sola fila de auditoría
  `invoicing.invoice.issued` en la misma transacción. Si algo falla, todo se revierte: el número no se consume y no queda hueco (A3).
  Emitir no mueve el libro mayor.
- **Idempotencia.** La clave se guarda en el documento (`request_key`, `request_hash` con el actor, el pago, el establecimiento y el
  punto): misma clave y misma solicitud devuelven la factura existente (`201`); misma clave y otra solicitud, `422
  idempotency-payload-mismatch`; otra clave para un pago ya facturado, `409 payment-already-invoiced`.
- **Rechazos con problema propio** (nunca un error genérico, `docs/04` §4.5; un rango pendiente, suspendido o vencido no se selecciona, así que responde `no-active-cai-range`; `CaiRangeNotActiveException` queda como defensa del dominio): `409 no-active-cai-range`, `409 cai-range-exhausted`, `409
  cai-range-deadline-passed`, `409 payment-not-invoiceable`, `409 payment-already-invoiced`, `422
  invoice-receiver-missing`, `422 payment-nothing-to-invoice`; un pago de otra institución o fuera del alcance del cajero (solo ve los
  que registró), `404`.
- **Lectura** (`GET /invoices/{id}` y `GET /invoices?paymentId=…&page&size&sort=issuedAt`, `invoicing:read`; paginada en el servidor,
  máximo 200). **Alcance (decisión del propietario, 2026-12-22):** un cajero ve solo las facturas de los pagos que registró (el mismo alcance que sus pagos; la factura de otro cajero responde `404 resource-not-found`, y la lista se filtra en el servidor con el total contado después del filtro); Contabilidad y Super Administrador ven todas las de la institución. El RTN del receptor **no se devuelve** (el registro de encargados tampoco lo muestra): la respuesta dice solo
  `receiverHasRtn`. Importes como `{ amount, currency }` con dos decimales.
- **Qué se factura.** Una línea por cargo aplicado en el pago, con lo que el cargo congeló al devengar (nombre del concepto y período,
  total, descuento, impuesto, tasa); lo pagado de más (crédito a favor) **queda fuera** de la factura (la factura de anticipos está fuera
  de alcance). Receptor: el encargado del pago o, si no tiene, el responsable de facturación vigente del estudiante; sin ninguno, se
  rechaza (**regla provisional**, pendiente del contador).
- **Lecturas entre módulos** (sin importar el dominio ajeno; interfaces con nombre de Spring Modulith): `payments.application.api`
  (`InvoiceablePayments`, pago y asignaciones con el bloqueo de la fila y el alcance del actor; `InvoicedPayments`, el puerto que
  implementa `invoicing`), `charges.application.api.ChargeFiscalSnapshots`, `guardians.application.billing.GuardianBillingDirectory`
  (único lugar que descifra el RTN del encargado) y `organization.application.directory.InstitutionIdentityDirectory`.
- **Reverso (S3).** `RequestPaymentReversal` y `DecidePaymentReversal` rechazan un pago con factura emitida: `409 payment-invoiced`, al
  solicitar y al aprobar (bajo el bloqueo del pago, así una emisión y un reverso se turnan). `payments` define la pregunta
  (`InvoicedPayments`) e `invoicing` la responde: sin ciclo de módulos.
- **Concurrencia (docs/09, F5).** Cincuenta emisiones simultáneas de cincuenta pagos distintos sobre un rango dan cincuenta correlativos
  consecutivos, sin colisión ni hueco, y varias emisiones simultáneas del mismo pago dan una sola factura (prueba
  `IssueInvoiceIT`). **Hallazgo y decisión (2026-12-21):** con `SERIALIZABLE` cada emisión que esperaba el bloqueo del rango fallaba con `40001` cuando la que lo tenía confirmaba, y una ráfaga de cincuenta agotaba los tres reintentos de ADR-0010. El propietario decidió emitir con `READ COMMITTED` y bloqueos de fila (nota fechada en ADR-0010): quien espera relee la fila confirmada, así que las cincuenta emisiones tienen éxito en la primera petición, sin reintentos del cliente; los guardas de V52 siguen como respaldo.

## Endpoints (borrador)

- `POST /api/v1/invoicing/invoices` (`paymentId`, establecimiento y punto de emisión; `Idempotency-Key`) → la factura emitida.
- `GET /api/v1/invoicing/invoices/{id}` y `GET /api/v1/invoicing/invoices?paymentId=…` (lista paginada en el servidor).

## Pantallas

- Detalle del pago confirmado: «Emitir factura» (con el punto de emisión preseleccionado si hay uno solo activo) o «Ver
  factura» si ya existe.
- Detalle de la factura en el área de facturación: número completo, CAI, emisor, receptor, líneas, impuesto, totales, huella.

## Casos límite

Dos emisiones simultáneas del mismo pago (una gana, la otra recibe la existente o un rechazo idempotente); 50 emisiones
simultáneas de pagos distintos producen 50 correlativos consecutivos sin colisión; último número del rango; día de la fecha
límite (válido) y el siguiente (rechazado); rango suspendido; pago declarado, rechazado o reversado; pago en USD; cargo exento;
pago parcial con prorrateo y redondeo; reverso de un pago facturado.

## Criterio de aceptación

Un pago confirmado se factura una sola vez con el correlativo siguiente de su rango, el documento no se puede modificar ni
borrar, la prueba de concurrencia de 50 emisiones pasa, y el reverso de un pago facturado se rechaza.
