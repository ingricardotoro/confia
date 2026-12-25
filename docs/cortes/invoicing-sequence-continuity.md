# Corte: continuidad de correlativos (invoicing)

Quinto corte de F5 (`docs/09-roadmap-y-fases.md`, entregable 8). Rama `feat/invoicing-sequence-continuity`.

> **Valores provisionales.** El propietario aprobó avanzar con los valores provisionales recomendados (2026-12-25). Todo lo
> marcado **PENDIENTE DE VALIDACIÓN** es provisional hasta que el contador lo valide (riesgo R02). Este corte solo lee:
> no emite, no anula y no mueve el libro mayor.

## Objetivo

Demostrar, por rango CAI, que la numeración fiscal no tiene huecos sin justificar: todo número consumido corresponde a un
documento emitido, y todo número de una factura anulada está respaldado por su decisión de anulación aprobada (INV-26,
INV-28; `docs/04` §4.4 y §11). Criterio de salida de F5: «El reporte de continuidad muestra cero huecos sin justificación».

## Fuera de alcance

Exportación (va con el libro de ventas, entregable 9), métrica `confia_fiscal_sequence_gaps` y alerta `FiscalSequenceGap`
(`docs/07`), publicación del evento `FiscalDocumentVoided`, entidad de punto de emisión, anulación de notas de crédito.

## Reglas (provisionales donde se indica)

- **Unidad.** Una fila por rango CAI, agrupada por establecimiento, punto de emisión y tipo de documento (factura y nota de
  crédito numeran en rangos propios). El número es único por rango (INV-26).
- **Cifras por rango.** Rango autorizado (desde, hasta), último número consumido (`current_number`), emitidos, vigentes
  (`issued` o `credited`), anulados y huecos sin justificar.
- **Hueco justificado.** Un número es justificado solo si su factura está `voided` **y** tiene una decisión de anulación
  `APPROVED`. El detalle muestra quién decidió, cuándo y el código del motivo; nunca el texto del motivo.
- **Hueco sin justificar.** Un número entre `range_from` y `current_number` sin documento, o una factura `voided` sin
  decisión aprobada. La base de datos hoy impide ambos (trigger de emisión y de anulación); el reporte lo demuestra y,
  si aparece, lo muestra como defecto de integridad grave, nunca lo oculta.
- **Contador adelantado.** Si `current_number` es mayor que el último número con documento, cada número de esa
  diferencia es un hueco sin justificar.
- **No utilizados.** Los números de `current_number + 1` a `range_to` de un rango suspendido, vencido o agotado antes de
  tiempo se muestran aparte como «no utilizados», no como huecos. **PENDIENTE DE VALIDACIÓN** si el SAR exige
  justificarlos.
- **Permisos.** Se exige `reporting:read` y `invoicing:read`. Alcance: toda la institución (aislamiento por institución con
  RLS). Ningún dato personal: solo números, estados, fechas, códigos y el actor de la decisión.

## Endpoints

Bajo la API administrativa, solo lectura, paginados en el servidor:

- Lista de rangos con sus cifras de continuidad, filtrable por tipo de documento y estado del rango.
- Detalle de un rango: sus cifras, los números anulados con su decisión y los huecos sin justificar.

## Pantallas

Área «Reportes» del panel con la entrada «Continuidad de correlativos»: la lista de rangos (huecos sin justificar
destacados; cero es el estado esperado) y su detalle. Textos en es-HN, AA y estados de carga, vacío, error y éxito.

## Casos límite

Rango sin documentos (todo «no utilizado»); rango agotado exacto; dos rangos consecutivos de la misma combinación (la
frontera no es hueco); factura anulada y vuelta a emitir para el mismo pago (dos números, uno anulado justificado);
factura con nota de crédito (vigente, no hueco); otra institución nunca visible; contador adelantado sembrado a mano en
la prueba (hueco sin justificar).

## Construido

Pendiente.
