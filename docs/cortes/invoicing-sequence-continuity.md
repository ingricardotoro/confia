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
- **Permisos.** Se exige `reporting:read` y `invoicing:export`: lo ven Super Administrador, Administrador, Contabilidad y
  Auditor, no el Cajero (`docs/03` §5.2 le da reportes solo de su caja; decisión del propietario, 2026-12-25). Alcance: toda la institución (aislamiento por institución con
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

Pendiente (la pantalla, T2). Lo siguiente es lo construido en T1 (backend y contrato).

### Construido (T1)

- **Dominio (`invoicing.domain`).** `RangeContinuity` deriva las cifras de un rango desde el rango y los conteos de sus documentos
  (`DocumentCounts`): emitidos, vigentes, anulados, anulados justificados, números consumidos sin documento (`missingNumbers`),
  anulados sin decisión aprobada, huecos sin justificar (suma de los dos últimos), documentos con número posterior al contador
  (defecto de integridad que no es hueco), números no utilizados y números disponibles. El estado mostrado es el del listado de
  rangos (un rango pendiente o activo vencido se muestra vencido). `NumberInterval` representa una corrida de números.
- **Aplicación.** `ViewSequenceContinuity` (solo lectura, en una sola instantánea de solo lectura `REPEATABLE READ` por petición, para
  que una emisión que confirma entre dos sentencias no deje cifras que se contradigan; día de Honduras) con el puerto
  `SequenceContinuityRepository`; vistas `RangeContinuityView` y `NumberIntervalView` para que `web` no toque `domain`.
  El detalle lista como máximo 200 intervalos sin documento (`gapIntervalsTruncated` indica que hay más; las cifras siguen exactas).
- **Infraestructura.** `JooqSequenceContinuityRepository`: las cifras de los rangos de una página se cuentan en una sola sentencia
  agrupada que lee también el contador; los números sin documento se hallan con una función de ventana sobre los documentos del rango
  (más un centinela tras el contador), de modo que un salto enorme del contador es un solo intervalo. Solo lectura, con parámetros
  vinculados. `JooqCaiRangeRepository` solo cambió `displayed` y `toDomain` de privados a visibles en el paquete, para reutilizar el
  mismo criterio de estado mostrado y la misma conversión de fila.
- **API (administrativa, solo GET).** `GET /api/v1/invoicing/sequence-continuity` (filtros `documentType` y `status`; `page`,
  `size` máximo 200 y `sort` en `establishmentCode` —por defecto, establecimiento, punto, tipo y primer número—, `rangeFrom`,
  `authorizedOn`, `issuanceDeadline`) y `GET /api/v1/invoicing/sequence-continuity/{id}` (cifras, intervalos sin documento y números
  anulados paginados, cada uno con quién decidió, cuándo y el código del motivo; nunca el texto). Se exige `reporting:read` y
  `invoicing:export` (`alsoRequired`; el Cajero queda fuera). Toda la institución, con aislamiento por RLS; el rango de otra institución es 404.
- **Decisiones.** La lectura del reporte no se audita (misma práctica de las demás lecturas de `invoicing`; solo se auditará la
  exportación, fuera de alcance). El cajero no lo ve: tiene `invoicing:read` pero no `invoicing:export`. Sin migración.
- **Contrato.** `apps/api/openapi/admin.openapi.json` regenerado (solo adiciones: las dos rutas y sus esquemas). `packages/contracts`
  no se edita a mano.
- **Pruebas.** Dominio (`RangeContinuityTest`), caso de uso (`ViewSequenceContinuityTest`), PostgreSQL real con Testcontainers
  (`SequenceContinuityIT`: todos los casos límite de esta nota; `SequenceContinuityRaceIT`: una emisión concurrente entre
  dos sentencias; `SequenceContinuityBoundsIT`: más de 200 intervalos, un salto de mil millones del contador, la lectura que deja los datos intactos; con el contador adelantado y el anulado sin decisión sembrados como
  superusuario con `session_replication_role = replica`), endpoints con el proceso administrativo real
  (`SequenceContinuityEndpointsIT`: permisos, 401/403/404/400, aislamiento entre instituciones, sin texto del motivo) y la prueba de
  decisión de cada permiso por separado (`PermissionedEndpointsTest`).
