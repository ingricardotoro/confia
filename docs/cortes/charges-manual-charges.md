# Corte: cargos manuales con aprobación (charges, corte 4a)

Fase F3, entregable 8: «Cargos manuales con motivo obligatorio y aprobación». Es el corte 4 que anunciaron
`docs/cortes/charges-accrual.md`, `charges-plans.md` y `charges-void-and-integrity.md` (INV-43: «la corrección es anular y
emitir un cargo manual»). Entrega: backend y contrato en un PR, pantallas en otro.

## Objetivo

Que un administrador solicite un cargo fuera del plan de cobro (un cobro omitido, una multa, la corrección de un cargo anulado)
con un motivo escrito, y que otra persona lo apruebe o lo rechace antes de que toque la cuenta del estudiante.

## Reglas e invariantes

- **Solicitud.** Estudiante con matrícula en la institución, concepto del catálogo (activo), mes del periodo (día 1), monto base
  `{amount, currency}` mayor que cero en la escala menor de la moneda (HNL o USD), vencimiento entre el inicio del mes y el fin del
  mes más 28 días, y motivo de 20 a 500 caracteres. Permiso `charges:create`.
- **El servidor calcula el resto** (regla 3 de CLAUDE.md): el impuesto con la tasa vigente del concepto a la fecha del periodo y el
  total = base + impuesto (INV-09, INV-10). Sin becas ni descuentos en este corte: descuento cero.
- **Pendiente no es cargo.** La solicitud vive en `charges_manual_charge_request` y no escribe en el libro mayor. Su estado
  (`PENDING`, `APPROVED`, `REJECTED`, `EXPIRED`) se deriva de una tabla de decisiones de solo inserción; nada se edita ni se borra.
- **Aprobación de cuatro ojos** (`docs/00-vision-y-alcance.md:98`, `docs/03-seguridad.md` §5.3). Permiso `charges:approve`
  (Administrador y Super Administrador). Quien aprueba o rechaza no puede ser quien solicitó: 403 `self-approval-forbidden`,
  comprobado en el caso de uso y por un disparador de la base, como en becas. Rechazar exige motivo de 20 a 500 caracteres.
- **Al aprobar**, en una sola transacción: bloqueo `FOR UPDATE` de la subcuenta del estudiante (ADR-0010), relectura de la
  solicitud bajo el bloqueo, cargo nuevo en `charges_charge` con origen `MANUAL` (INV-13), asiento `CHARGE` por
  `LedgerPostingApi.postCharge` con las cuentas del concepto, y la decisión. Recalcula el impuesto a la fecha de aprobación de la
  tasa vigente para el periodo; si cambió respecto de lo que se mostró al solicitar, 409 `manual-charge-terms-changed`.
- **Vence a las 72 horas** (`docs/03-seguridad.md` §5.3). Se deriva al leer, sin tarea en segundo plano: una solicitud pendiente
  con más de 72 horas se muestra `EXPIRED` y aprobarla responde 409 `approval-expired`. Sin notificación en este corte.
- **Idempotencia** (regla 6). Solicitar y aprobar exigen `Idempotency-Key`; misma clave y mismo cuerpo devuelven el mismo
  resultado; otro cuerpo u otro actor, 422 `idempotency-payload-mismatch`.
- **Auditoría** (regla 14): `charges.manual_charge.requested`, `.approved`, `.rejected`. La bitácora guarda el hash SHA-256 del
  motivo, no el texto; el texto vive solo en la solicitud y en la decisión. El libro recibe una frase fija.
- **Anulación.** Un cargo manual aprobado se anula como cualquier otro (`charges:void`, corte 3b).

## Endpoints (`/api/v1/charges`)

| Ruta | Permiso | Resultado |
|---|---|---|
| `POST /manual-charge-requests` con `Idempotency-Key` | `charges:create` | 201 con la solicitud pendiente y su impuesto y total calculados |
| `GET /manual-charge-requests` (`status`, `studentId`, `page`, `size`) | `charges:read` | Página de solicitudes con estado derivado |
| `GET /manual-charge-requests/{id}` | `charges:read` | Solicitud con su decisión |
| `POST /manual-charge-requests/{id}/approve` con `Idempotency-Key` | `charges:approve` | 200 con la solicitud aprobada y el cargo creado |
| `POST /manual-charge-requests/{id}/reject` con `Idempotency-Key`, cuerpo `{reason}` | `charges:approve` | 200 con la solicitud rechazada |

Otra institución e identificador desconocido: 404 `resource-not-found`. Decidir una solicitud ya decidida: 409
`manual-charge-already-decided`.

## Pantallas (panel administrativo)

- En los cargos del estudiante, la acción «Solicitar cargo manual» (con `charges:create`) abre un formulario: concepto, mes, monto,
  vencimiento y motivo; al guardar muestra el impuesto y el total que calculó el servidor.
- Bandeja «Solicitudes de cargos manuales» con filtro por estado; el detalle muestra solicitante, motivo, importes y vencimiento, y
  ofrece «Aprobar» y «Rechazar» (con `charges:approve`) solo a quien no la solicitó.

## Casos límite

Monto cero, negativo, con más decimales que la moneda o en otra moneda; concepto inactivo o de otra institución; vencimiento fuera
de rango; motivo corto o ausente; aprobar la propia solicitud; aprobar dos veces o aprobar y rechazar a la vez desde dos
peticiones; aprobar a las 72 horas y un minuto; tasa de impuesto cambiada entre solicitud y aprobación; falta de
`Idempotency-Key`; estudiante sin matrícula; anular después un cargo manual.

## Criterio de aceptación

Un administrador solicita un cargo manual de L 500.00 por «Reposición de carné» con motivo; el saldo del estudiante no cambia. El
mismo administrador no puede aprobarlo (403). Otro administrador lo aprueba: aparece un cargo `MANUAL` en la lista del estudiante,
el estado de cuenta suma L 500.00 más impuesto, el libro cuadra y la bitácora tiene solicitud y aprobación con actores distintos.

## Decisiones del propietario (2026-11-30)

- Todo cargo manual lo aprueba siempre otra persona, sin umbral.
- Solicitan y aprueban Administrador o Super Administrador (`charges:create` / `charges:approve`), siempre persona distinta.
- Las solicitudes pendientes vencen a las 72 horas, sin aviso.
- Se captura concepto, mes, monto base y vencimiento; el impuesto lo aplica el servidor con la tasa vigente del concepto.
