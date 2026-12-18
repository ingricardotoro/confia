# Corte: rangos CAI (invoicing)

Primer corte de F5 (`docs/09-roadmap-y-fases.md`, entregables 1 y 7). Rama `feat/invoicing-cai-ranges`.

> **Valores provisionales.** El propietario decidió el 2026-12-18 avanzar sin la validación del contador. Todo valor marcado
> **PENDIENTE DE VALIDACIÓN** en `docs/04-cumplimiento-fiscal-sar.md` (longitud del CAI, formato de los códigos, umbrales) se
> trata como provisional y no se emite ningún documento fiscal real hasta validarlo (riesgo R02).

## Objetivo

Registrar los rangos CAI que autoriza el SAR, activarlos con doble control y ver su consumo: porcentaje usado, correlativos
restantes, días hasta la fecha límite de emisión y nivel de alerta. Es la base que el corte de emisión usará para asignar
correlativos.

## Fuera de alcance

Emisión de documentos, asignación de correlativos, umbrales configurables por institución y el evento
`CaiRangeThresholdReached` (corte siguiente), caducidad de 72 horas de una aprobación pendiente, y la entidad `IssuancePoint`.
En este corte el establecimiento y el punto de emisión son códigos del rango (`docs/04` §3).

## Modelo y reglas (`docs/04` §3 a §5; INV-26 e INV-27 de `docs/02` §5)

- `CaiRange`: CAI, tipo de documento (`invoice`, `credit_note`, `debit_note`, `receipt`), código de establecimiento y de punto
  de emisión, `range_from` > 0, `range_to` ≥ `range_from`, `authorized_on`, `issuance_deadline` > `authorized_on`,
  `current_number` = `range_from - 1` al registrarse, estado `pending | active | exhausted | expired | suspended`.
- Lo autorizado por el SAR es inmutable: la base rechaza cambiar CAI, tipo, códigos, límites y fechas, y rechaza todo borrado.
- **Doble control (`docs/03` §5.3).** Registrar exige `invoicing:configure` (Contabilidad y Super Administrador) y deja el rango
  `pending`. Activarlo exige `invoicing:approve` y una persona distinta de quien lo registró.
- A lo sumo un rango `active` por institución, establecimiento, punto de emisión y tipo de documento.
- Dos rangos de la misma combinación no se solapan (supuesto, pendiente de validar con el contador).
- Suspender (`pending` o `active` → `suspended`) exige `invoicing:approve` y un motivo. No hay reactivación en este corte.
- Vencido: si hoy en Honduras es posterior a `issuance_deadline`, el rango se muestra `expired` y no se puede activar.
- Niveles de alerta provisionales (`docs/04` §5):
  - por consumo: 70 % informativo, 85 % advertencia, 95 % crítico;
  - por días restantes: 60, 30 y 15.
  
  Se calculan al leer el rango.

## API (`invoicing:configure`, `invoicing:approve`, `invoicing:read`)

| Método y ruta | Permiso |
|---|---|
| `GET /api/v1/invoicing/cai-ranges` (paginado, filtro por estado) | `invoicing:read` |
| `GET /api/v1/invoicing/cai-ranges/{id}` | `invoicing:read` |
| `POST /api/v1/invoicing/cai-ranges` | `invoicing:configure` |
| `POST /api/v1/invoicing/cai-ranges/{id}/activation` | `invoicing:approve` |
| `POST /api/v1/invoicing/cai-ranges/{id}/suspension` | `invoicing:approve` |

Cada escritura se audita (`invoicing.cai-range.registered|activated|suspended`). Otra institución recibe 404.

## Pantallas (admin-web)

Entrada «Rangos CAI» en el módulo Configuración:
- un listado con barra de consumo, días restantes y nivel;
- un formulario de registro;
- un detalle con «Activar» y «Suspender», que solo se muestran a quien tiene permiso y nunca a quien registró el rango.

## Casos límite a probar

- Rango de un solo número.
- `range_to` < `range_from`.
- Fecha límite igual a la autorización.
- Activar el propio registro.
- Activar con otro rango activo en la misma combinación.
- Solape parcial y total.
- Activar un rango vencido.
- Consumo 0 %, 70 %, 85 %, 95 % y 100 %.
- Último día antes de la fecha límite y el día después.
- Cambio de fecha en Honduras frente a UTC.
- Otra institución.
- El Cajero sin `invoicing:configure`.

## Criterio de aceptación

- Contabilidad registra un rango.
- Otra persona lo activa y quien lo registró no puede.
- El listado muestra el consumo y los días restantes calculados con el día de Honduras.
- La base rechaza la edición y el borrado.
