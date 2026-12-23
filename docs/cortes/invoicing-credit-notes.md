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

## Endpoints (borrador)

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
- **Pendiente para T2.** Que toda nota tenga su asiento y su fila de crédito (comprobación diferida del lado del documento, con el caso
  de uso); una nota por estudiante (la fila de crédito es una por nota); el lector de pagos debe conocer el método `CREDIT_NOTE`.
- **Dominio (ajuste).** Cada línea cabe en lo que la base acepta al confirmar (impuesto, descuento y base dentro de lo que queda, base
  mayor que cero); si no cabe, `CreditNoteExceedsUncreditedException`. La diferencia de redondeo va a la última línea parcial que pueda
  absorberla; si ninguna puede, cada línea conserva su redondeo (la nota sigue siendo válida). Propiedad jqwik con semilla fija.
- **Pendiente (T2 y corte de anulación).** El reverso del asiento `CREDIT_NOTE` lo impide la base; `LedgerTransaction.reverse` (módulo
  ledger) debería además negarlo con un error de dominio. Que el estudiante de la fila de crédito sea el del pago de la factura (A5);
  la negativa en la base de acreditar una factura anulada (A6) llega con el corte de anulación; A7 según el verificador.
