# Corte: notas de crédito (invoicing)

Tercer corte de F5 (`docs/09-roadmap-y-fases.md`, entregable 6, brecha B5). Rama `feat/invoicing-credit-notes`.

> **Valores provisionales.** La guía `confia-sar-invoicing` pide no implementar la nota de crédito sin la confirmación
> normativa. El propietario decidió avanzar con los valores recomendados (2026-12-22: «avancemos con valores provisionales
> recomendados»). Todo lo marcado **PENDIENTE DE VALIDACIÓN** es provisional y **no se emite ninguna nota real hasta que el
> contador lo valide** (riesgo R02). A diferencia de la factura, este corte **mueve el libro mayor**.

## Objetivo

Corregir total o parcialmente una factura emitida con un documento fiscal nuevo, inmutable, con su propio correlativo, que
revierte en el libro mayor lo acreditado y deja ese monto como saldo a favor del estudiante.

## Fuera de alcance

Anulación de facturas, nota de débito, lista de notas de crédito, umbral de doble aprobación, reembolso automático, PDF.

## Reglas (provisionales donde se indica)

- **Qué se acredita.** Una factura `issued` o `credited`, nunca una anulada. Por línea: cada línea acredita un importe mayor
  que cero y no mayor que lo no acreditado de esa línea de la factura (INV-29, sobre la suma de notas previas). Total o parcial;
  varias notas parciales. Impuesto y descuento se prorratean con `HALF_UP` a dos decimales; la diferencia de redondeo va a la
  última línea y la nota que acredita todo lo pendiente de una línea acredita exactamente ese resto, sin recalcularlo.
  *Provisional: acreditar por línea y el prorrateo del impuesto.*
- **Quién.** `invoicing:void` (Contabilidad y Super Administrador), con motivo obligatorio de un catálogo provisional
  (error en el monto, error en el concepto, beca o descuento posterior, devolución del pago, otro con texto). La persona debe
  ser distinta de quien emitió la factura (segregación, `docs/03`). `Idempotency-Key` obligatorio.
- **Número.** Rango CAI activo de tipo `credit_note` del mismo establecimiento y punto de emisión; código de tipo `03`
  **provisional**; mismas reglas de correlativo que la factura (bloqueo de fila, sin huecos).
- **Libro mayor.** En la misma transacción, un asiento `CREDIT_NOTE` con motivo, construido con las **cuentas del asiento
  original del cargo** (no con el mapa vigente): Dr ingreso (base acreditada), Cr beneficios (descuento acreditado),
  Dr impuesto por pagar (impuesto acreditado), Cr cuenta por cobrar del estudiante (total acreditado). Por cargo, lo
  acreditado nunca supera lo que registró el asiento del cargo, neto de notas previas. *Provisional: que se revierta el ISV.*
- **Saldo a favor.** Lo acreditado queda como saldo a favor: un registro de pago de origen «nota de crédito», enlazado a la
  nota y a su asiento, que los flujos existentes pueden aplicar, transferir o reembolsar. La base impide facturarlo,
  reversarlo, conciliarlo o contarlo en el cierre de caja. Nunca se aplica solo a lo que el estudiante aún debe.
- **Cargo.** No cambia de estado (sigue pagado); su saldo no cambia. Reducir lo que aún se debe de un cargo es un ajuste de
  cargo, no una nota de crédito. Corrige `docs/02` §6.1 (`paid → reversed` por nota total revertiría el ingreso dos veces).
- **Factura original.** Pasa a `credited` con la primera nota y sigue así; nunca se edita (INV-25).
- **Reverso del pago facturado.** Sigue bloqueado: el dinero vuelve por nota de crédito, saldo a favor y reembolso.
- **Bloqueos.** Cuenta del estudiante, luego la factura, luego el rango de notas de crédito.

## Endpoints

`POST /api/v1/invoicing/invoices/{id}/credit-notes` (líneas, motivo; `Idempotency-Key`), `GET /api/v1/invoicing/credit-notes/{id}`;
el detalle de la factura muestra sus notas y lo no acreditado por línea.

## Pantallas

En el detalle de la factura, «Emitir nota de crédito» (importes por línea, motivo, confirmación); detalle de la nota; el
estado de cuenta muestra la línea `CREDIT_NOTE` y el saldo a favor su origen.

## Casos límite

Acreditar más de lo pendiente; dos notas parciales simultáneas sobre la misma línea; la nota que agota la línea; redondeo con
varias notas; línea exenta; USD; factura anulada; sin rango de notas activo; misma persona que emitió la factura; reverso del
pago después de una nota; aplicar y reembolsar el saldo a favor; cambio del mapa de cuentas entre el cargo y la nota.

## Criterio de aceptación

Una nota de crédito acredita como máximo lo no acreditado (INV-29) incluso bajo concurrencia, el asiento cuadra con las cuentas
del cargo original, el saldo a favor que deja se puede reembolsar por el flujo existente, y nada se acredita dos veces.

## Modelo construido (T1: esquema y dominio)

Provisional como el resto (R02). Migraciones `V53` (invoicing) y `V54` (payments).

- **Nota en la base (V53).** Mismas tablas que la factura: el documento gana `original_document_id`, `credit_reason_code`,
  `credit_reason_text` y la línea `original_line_id`. El actor de la nota es `issued_by`. La nota lleva el `payment_id` y la moneda de
  su factura (columna sin relajar). Número de un rango `credit_note` (la guarda de V52 ya compara el tipo). La guarda exige factura
  de la institución, mismo establecimiento y punto de emisión, distinto emisor, no anterior a la factura; las líneas nombran líneas de esa factura y repiten cargo y tasa.
- **INV-29 en la base.** Disparador diferido por línea de nota: total, impuesto, descuento y base acreditados nunca superan la línea,
  también entre transacciones; el documento y la línea bloquean la factura (`FOR UPDATE`) y la comprobación se niega bajo
  `REPEATABLE READ`. La factura pasa `issued -> credited` solo con una nota suya; `voided` queda cerrado hasta el corte de anulación.
  El rol de la aplicación recibe `UPDATE (status)` y nada más.
- **Crédito del estudiante (V54).** `payments_payment` gana `source_kind` (`payment` por defecto, `credit_note`) y `credit_note_id`
  (único); la fila nace `confirmed`, método `CREDIT_NOTE`, sin sesión, movimiento, referencia ni encargado, y se contabiliza con la
  transacción `CREDIT_NOTE` (módulo `invoicing`, fuente = la nota, abona la subcuenta del estudiante). La base la rechaza para
  reverso (también del asiento `CREDIT_NOTE` en el libro, desde cualquier módulo), decisión, cambio, borrado y factura, y una transacción `CREDIT_NOTE` sin fila que la reclame no se confirma.
  No hay conciliación bancaria de pagos en el esquema.
- **Dominio.** `CreditNote.issue` (prorrateo `HALF_UP` desde la línea original; línea cerrada = resto exacto; diferencia de redondeo
  entre líneas a la última no cerrada; tipo `03` provisional), `CreditableInvoice`, `CreditableLine`, `CreditRequestLine`, `CreditNoteReason`.
- **Pendiente para T2 (hecho, ver «Modelo construido (T2)»).** Que toda nota tenga su asiento y su fila de crédito (comprobación diferida del lado del documento, con el caso
  de uso); una nota por estudiante (la fila de crédito es una por nota); el lector de pagos debe conocer el método `CREDIT_NOTE`.
- **Dominio (ajuste).** Cada línea cabe en lo que la base acepta al confirmar (impuesto, descuento y base dentro de lo que queda, base
  mayor que cero); si no cabe, `CreditNoteExceedsUncreditedException`. La diferencia de redondeo va a la última línea parcial que pueda
  absorberla; si ninguna puede, cada línea conserva su redondeo (la nota sigue siendo válida). Propiedad jqwik con semilla fija.
- **Pendiente (T2 y corte de anulación).** *Hecho en T2: el rechazo en `LedgerTransaction.mirror` y A5 (V55).* El reverso del asiento `CREDIT_NOTE` lo impide la base; `LedgerTransaction.reverse` (módulo
  ledger) debería además negarlo con un error de dominio. Que el estudiante de la fila de crédito sea el del pago de la factura (A5);
  la negativa en la base de acreditar una factura anulada (A6) llega con el corte de anulación; A7 según el verificador.

## Modelo construido (T2: aplicación y API)

Provisional como el resto (R02). Migración `V55`; sin cambios de esquema fuera de ella.

- **Caso de uso `IssueCreditNote`.** Una transacción de `READ COMMITTED` abierta por el componente transaccional, con la clave
  `Idempotency-Key` obligatoria y guardada con la nota (misma clave y misma petición, la misma nota; otra petición u otra persona,
  `idempotency-payload-mismatch`). Bloqueos en este orden: la subcuenta del estudiante en el libro, la fila de la factura
  (`FOR UPDATE`, y todo lo que se lee de ella se lee después del bloqueo) y la fila del rango de notas del mismo establecimiento y
  punto de emisión que la factura. En la misma transacción: contador del rango, nota y líneas, factura a `credited` (solo la primera
  vez), asiento `CREDIT_NOTE`, fila del saldo a favor y entrada de auditoría. Si algo falla, nada queda y el número no se consume.
- **Asiento.** Lo arma `CreditNoteLedgerPlan` (dominio) con el asiento **original** de cada cargo, leído por el libro
  (`LedgerIntegrityApi.entriesOfSources`): el ingreso (haber de tipo `INCOME`), el impuesto por pagar (haber de tipo `LIABILITY`), el
  descuento (debe sin estudiante) y la cuenta por cobrar (el único debe con estudiante). Debe ingreso y debe impuesto, haber
  beneficios y haber cuenta por cobrar del estudiante; los cargos que usaron la misma cuenta comparten una entrada. Por cargo, la base,
  el descuento y el impuesto acreditados, contando las notas previas de **cualquier** factura del cargo, no superan lo que registró el
  asiento (`credit-note-exceeds-charge-posting`). El motivo del asiento es el número de la nota y el código del motivo, nunca el texto libre.
- **Un estudiante por nota (decisión).** El saldo a favor es una fila del estudiante del pago de la factura (A5). Si algún cargo de las
  líneas pertenece a otro estudiante (por ejemplo, un crédito transferido a un hermano se aplicó a su cargo), la nota se rechaza con
  `credit-note-students-differ` (409). Acreditar esos cargos queda para un corte propio si el contador lo pide.
- **Saldo a favor y pagos.** `CreditNoteCredits` (API pública de `payments`) escribe la fila `CREDIT_NOTE`; `PaymentMethod.CREDIT_NOTE`
  se puede listar y leer, pero no se elige para registrar un pago ni para entregar un reembolso, y la fila no se reversa
  (`PaymentNotReversibleException`). La aplicación, la transferencia y el reembolso la leen como a cualquier crédito. Una factura con
  nota sigue sin permitir el reverso del pago (`payment-invoiced`, con el mensaje actualizado). `LedgerTransaction.mirror` rechaza un
  asiento `CREDIT_NOTE` (la base ya lo hacía desde V54).
- **V55.** Disparador diferido en el documento: toda nota con su asiento `CREDIT_NOTE` del módulo `invoicing` y su fila de crédito, y
  el crédito del estudiante del pago de su factura cuando ese pago existe. Cierra los pendientes de T1 (comprobación del lado del
  documento y A5). Las pruebas de esquema de T1 que confirman notas dejan ahora también su asiento y su crédito
  (`FiscalDocumentSql.seedCreditLedger` y `leaveCredit`).
- **Endpoints.** `POST /api/v1/invoicing/invoices/{id}/credit-notes` (permiso `invoicing:void`, Contabilidad y Super Administrador;
  cabecera `Idempotency-Key`; cuerpo `lines[{lineNumber, amount{amount,currency}}]`, `reason`, `reasonText`) y
  `GET /api/v1/invoicing/credit-notes/{id}` (`invoicing:read`, con el mismo alcance que la factura: el cajero solo ve las notas de
  sus pagos). El detalle de la factura añade `creditNotes` y, por línea, `uncreditedTotal` (el servidor siempre los envía; en el contrato son opcionales para no romper a los clientes anteriores). Códigos: `credit-note-exceeds-uncredited`
  (422), `credit-note-reason-required` (422), `credit-note-same-actor` (403), `credit-note-invoice-voided` (409),
  `credit-note-exceeds-charge-posting` (409), `credit-note-students-differ` (409), `no-active-cai-range` (409), `invalid-fiscal-document`
  (422, línea o importe inválidos) e `idempotency-payload-mismatch` (422).
- **Auditoría.** Una entrada `invoicing.credit-note.issued` por nota, con número, rango, factura, pago, totales, código del motivo, el
  asiento y el crédito que dejó; sin RTN, sin nombres y sin el texto libre del motivo.
- **Límites conocidos.** (1) Todavía no hay flujo de pagos en dólares, así que la nota en USD se prueba en el dominio y no de punta a
  punta. (2) La factura anulada se rechaza en el dominio; la base la mantiene cerrada hasta el corte de anulación. (3) Si una cuenta del
  libro se desactivó después del cargo, el libro rechaza el asiento de la nota (no se acredita contra una cuenta inactiva). (4) La lista de
  notas y la pantalla son de T3.

## Modelo construido (T3: pantallas)

Provisional como el resto (R02). Sin cambios de backend más allá de que el contrato nombra su propia línea de la petición (`IssueCreditNoteLine`, commit `909b8013`): el esquema anterior colisionaba con el nombre de la línea de la simulación de cargos.

- **Acción.** «Emitir nota de crédito» en el detalle de la factura, solo con `invoicing:void`, en una factura que no está anulada y que aún tiene algo por acreditar en alguna línea (si el servidor no envía lo pendiente de una línea, se ofrece y decide el servidor). La interfaz solo oculta: el servidor decide el permiso, la segregación (quien emitió la factura no la acredita), cada importe contra lo pendiente bajo bloqueo y el rango de notas de crédito.
- **Formulario en dos pasos.** Primer paso: un importe por línea (texto, con el impuesto incluido; vacío = no se acredita), junto a lo que el servidor dice que queda por acreditar de esa línea y un botón «Todo lo pendiente» que copia ese texto; motivo del catálogo (error en el monto, error en el concepto, beca o descuento posterior, devolución del pago, otro) y explicación, obligatoria con «otro». La cota por línea se compara **como texto, dígito a dígito** (`isAboveDecimal`): el navegador no convierte importes a número ni suma ni redondea; el servidor vuelve a comprobar. Segundo paso: la confirmación repite factura, líneas con su importe, motivo y consecuencias (número del rango, no se edita ni se borra, deja saldo a favor), sin ningún total: lo calcula el servidor y llega en la respuesta.
- **Clave de idempotencia.** Una por intención del usuario (huella de factura, líneas y motivo): se reutiliza mientras el resultado sea desconocido (red, respuesta ilegible, 5xx), también si vuelve al primer paso y confirma lo mismo; se renueva tras una negativa definitiva y cuando cambia lo que se envía. Sin actualización optimista; el botón queda ocupado mientras la petición está en vuelo.
- **Mensajes.** Cada código del endpoint tiene su texto en es-HN: `credit-note-exceeds-uncredited` (y relee la factura), `credit-note-reason-required`, `credit-note-same-actor`, `credit-note-invoice-voided` (relee), `credit-note-exceeds-charge-posting`, `credit-note-students-differ`, `invalid-fiscal-document`, y `no-active-cai-range` con texto de notas de crédito (no de facturas). `idempotency-payload-mismatch` y los demás pasan por el clasificador compartido. Los errores de campo del 400 caen en la línea enviada.
- **Tras la escritura** se releen: las facturas (detalle y listados), las notas de crédito, los pagos (el crédito del estudiante, su saldo y sus aplicaciones cuelgan de ahí), los estados de cuenta y los cargos del estudiante. Los indicadores del tablero no tienen consulta todavía.
- **Detalle de la factura.** Columna «Por acreditar» y la lista de notas de la factura (número como enlace, fecha, motivo, total acreditado) con su estado vacío.
- **Detalle de la nota.** Ruta `/invoicing/credit-notes/$creditNoteId` (`invoicing:read`, como el resto del área): número, factura original (enlace), estado, emisor (cuenta), motivo y su explicación, CAI, rango y fecha límite, receptor sin RTN, líneas con la línea de la factura que corrigen, totales y huella, con aviso de nota recién emitida (en el historial, no en la dirección) y carga, error, bloqueo (404 y 403) y reintento.
- **Etiquetas.** `charges.statement.kinds.CREDIT_NOTE` y `payments.methods.CREDIT_NOTE` ya existían. El saldo a favor que dejó una nota (pago de método `CREDIT_NOTE`) no ofrece «Emitir factura» ni «Solicitar reverso» (la base los rechaza) y ni siquiera consulta su factura; el formulario de registro de pagos sigue con solo efectivo y transferencia. El mensaje de `payment-invoiced` ya remite a la nota de crédito.
- **Simulador y puerta.** El simulador de la API (`e2e/mock-api`) emite y lee notas con las negativas del servidor en su orden; presets `invoicing-credit` (factura emitida por otra cuenta) e `invoicing-credit-no-range`. Recorrido `invoicing-credit-notes.e2e.ts`; la ruta nueva está en el pin de rutas (AW59) y seis combinaciones nuevas en la matriz de la puerta de axe.
- **Límites.** La lista global de notas de crédito sigue fuera de alcance (solo se llega desde la factura o por su dirección). La nota emitida por el simulador no mueve el libro ni el saldo del estudiante en pantalla: eso es del backend (ITs de T2).
