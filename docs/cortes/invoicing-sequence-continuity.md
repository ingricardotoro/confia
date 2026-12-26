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

Construido en dos tareas: T1 (backend y contrato) y T2 (pantallas del panel).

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

### Construido (T2)

- **Área y entrada.** Módulo nuevo «Reportes» del panel (último del lanzador; sin color propio, porque el lanzador tiene cinco colores y uno por módulo ya
  existente) con la entrada «Continuidad de correlativos». Las rutas van en inglés, como el resto del panel: `/reports` lleva a
  `/reports/sequence-continuity` (la lista) y `/reports/sequence-continuity/{id}` (el detalle). El área vive en `features/reporting`, que registra su
  entrada y sus rutas como cualquier otra funcionalidad.
- **Permisos en la interfaz.** La entrada, y la página, se muestran solo a una sesión que tiene `reporting:read` **e** `invoicing:export`: la entrada declara
  `alsoRequired` (segundo permiso), que el menú y la protección de rutas del panel respetan; sin ambos se ve «Sin acceso» y no se pide nada al servidor. Es solo
  presentación: el servidor decide cada petición (el Cajero tiene `invoicing:read` pero no `invoicing:export`). Los dos códigos se añadieron a la lista de
  permisos del panel.
- **Lista.** Una fila por rango CAI con el CAI (enlace al detalle), tipo de documento, establecimiento, punto de emisión, rango autorizado, estado, último
  número asignado, emitidos, vigentes, anulados, anulados justificados, huecos sin justificar, números sin consumir y bandera de integridad. Cero huecos es el estado
  tranquilo («Sin huecos»); uno o más se destacan con texto («2 huecos sin justificar») y la insignia «Defecto de integridad», nunca solo con color. Los números
  sin consumir se llaman «disponibles» en un rango pendiente o activo y «no utilizados» en uno suspendido, vencido o agotado (nunca huecos). Paginación, orden
  (establecimiento y primer número) y los dos filtros (tipo de documento y estado) viajan al servidor y viven en la dirección; el navegador no filtra, no ordena ni
  cuenta. Una nota en pantalla dice «PENDIENTE DE VALIDACIÓN» (valores provisionales hasta que el contador los valide, R02).
- **Detalle.** El veredicto en palabras («Sin huecos sin justificar» o «Defecto de integridad grave», también cuando solo hay documentos posteriores al contador),
  las cifras del rango, los intervalos de números consumidos sin documento (con un aviso cuando el servidor los truncó: `gapIntervalsTruncated`) y los números
  anulados, paginados y ordenados en el servidor (página y orden en la dirección), cada uno con quién decidió, cuándo y el motivo de un catálogo (los mismos nombres
  de las pantallas de anulación); un número anulado sin decisión aprobada se marca «Sin decisión aprobada». El texto del motivo no llega ni se muestra jamás.
- **Estados y accesibilidad.** Carga con esqueleto, vacío («Todavía no hay rangos CAI que revisar», o «Ningún registro coincide» con filtros), error con
  identificador de soporte y reintento, 404 y 403 dichos con claridad y el camino de vuelta, y éxito. Textos en es-HN en el catálogo (se reutilizaron los de
  Rangos CAI y Anulaciones; el catálogo tipado no admite muchas claves más sin superar el límite de complejidad del compilador, TS2859). Sin violaciones
  críticas de axe en los nueve estados nuevos de la puerta, en los dos temas.
- **Solo lectura.** Ninguna escritura ni `Idempotency-Key`; no hay aritmética ni dinero (todo son enteros que cuenta el servidor, formateados con `Intl`). Como el
  reporte se lee de nuevo cada vez que se abre, ninguna emisión ni anulación necesita conocer sus claves de consulta.
- **Pruebas.** Componente (`SequenceContinuityView`, `SequenceContinuityDetailView`), rutas reales con MSW (`SequenceContinuity.test.tsx`: peticiones al servidor con
  paginación, orden y filtros, los cuatro estados, solo lectura), operaciones, modelo del simulador y recorridos de Playwright
  (`invoicing-sequence-continuity.e2e.ts`) más la matriz de accesibilidad.
