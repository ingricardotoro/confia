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
- **Idempotencia** (regla 6). Solicitar, aprobar y rechazar exigen `Idempotency-Key`; misma clave y mismo cuerpo devuelven el mismo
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

## Lo que se construyó (backend y contrato, PR 4a)

- **Migración V44.** `charges_manual_charge_request` y `charges_manual_charge_decision`, ambas de solo inserción (sin `UPDATE`,
  `DELETE` ni `TRUNCATE` para nadie, ni siquiera el dueño), con RLS forzada por institución. El estado nunca se guarda: se deriva de
  la decisión y del reloj. Disparadores de la base: quien solicita es la cuenta de la sesión y el estudiante tiene matrícula
  (`student-not-enrolled`); quien decide es la cuenta de la sesión y no es quien solicitó (`self_chk`); la decisión llega dentro de las
  72 horas de la solicitud y no antes; una aprobación nombra el cargo `MANUAL` que la solicitud pidió (mismo estudiante, concepto,
  mes, vencimiento e importes, creado por el aprobador); una decisión por solicitud y una clave por decisión. Además, un cargo
  `MANUAL` que ninguna aprobación nombra al terminar la transacción no se confirma (disparador diferido), de modo que no existe un cargo
  manual sin segunda persona aunque falle la aplicación.
- **«Estudiante con matrícula».** Ningún puerto de `students` dice si un estudiante tiene matrícula, y `charges` no puede leer sus
  tablas; la regla vive en el disparador de la solicitud y el adaptador traduce su violación (`23514` con la restricción
  `charges_manual_charge_request_enrolled_chk`) a `409 student-not-enrolled`. Un estudiante inactivo responde `409 inactive-reference`.
- **Fecha del asiento.** El asiento `CHARGE` de un cargo manual se fecha el primer día del mes del cargo, como el del devengo
  automático; el estado de cuenta de ese mes lo incluye aunque se apruebe después. La forma del asiento (cuenta por cobrar, ingreso de
  la categoría, impuesto por pagar) es la misma que la del devengo: ambos usan `ChargePostings`.
- **Impuesto.** El mismo cálculo del motor de devengo (`ChargeTax.taxable`, redondeo único `HALF_UP`) sobre la base, con la tasa vigente
  el primer día del mes, sin descuento. Si la tasa del concepto no se puede aplicar al solicitar: `409 manual-charge-tax-unavailable`;
  al aprobar, una tasa distinta, inactiva o fuera de vigencia, o un cambio de categoría del concepto, es `409
  manual-charge-terms-changed`; un concepto desactivado es `409 inactive-reference`. Un mapa de cuentas que no puede contabilizar el
  cargo es `409 posting-accounts-incomplete` (se comprueba al solicitar y otra vez al aprobar).
- **Orden de las reglas al decidir:** primero la segunda persona (403), luego «ya decidida» (409), luego «vencida» (409): quien
  solicitó nunca aprende el estado de su propia solicitud. Un vencimiento exacto de 72 horas todavía se puede decidir; pasado un
  milisegundo, no.
- **Concurrencia.** Aprobar bloquea la subcuenta del estudiante `FOR UPDATE` antes de releer la decisión (orden de ADR-0010);
  aprobar y rechazar a la vez se resuelven en la base por la unicidad de la decisión por solicitud: gana una, la otra se revierte
  entera y responde `409 manual-charge-already-decided`. Rechazar no toma ningún bloqueo (no toca el libro).
- **Auditoría.** `charges.manual_charge.requested|approved|rejected`; el `reason` de la entrada es el SHA-256 del motivo y solo se
  guarda su longitud; la aprobación registra al aprobador como `approver_id`. Las lecturas (bandeja y detalle) no se auditan.
  `LedgerPostingApi.postCharge` no recibe motivo, así que no hay «frase fija» en el libro para un cargo (solo la hay en una reversa).
- **Contrato.** Cinco operaciones nuevas bajo `/api/v1/charges/manual-charge-requests` (`requestManualCharge`,
  `listManualChargeRequests`, `getManualChargeRequest`, `approveManualChargeRequest`, `rejectManualChargeRequest`). La respuesta
  añade `studentCode`, `conceptCode`, `conceptName`, `taxRatePercent`, `expiresAt` y `decision` (con `chargeId` en una aprobación).
  Códigos nuevos de Problem Details: `approval-expired`, `manual-charge-already-decided`, `manual-charge-terms-changed`,
  `manual-charge-tax-unavailable` y `student-not-enrolled` (todos 409); `self-approval-forbidden` y `posting-accounts-incomplete` ya
  existían. El frontend debe añadirlos a sus claves de error.

## Lo que se construyó (pantallas, PR 4a)

- **Solicitar.** En `/charges/student-charges`, con un estudiante elegido y el permiso `charges:create`, la acción «Solicitar cargo manual» abre el formulario (concepto activo del catálogo, moneda, monto base, mes, vencimiento y motivo de 20 a 500 caracteres). Se valida en el cliente con el esquema generado y con las reglas de caracteres del monto; el servidor decide lo demás: los errores 400 caen en su campo (el monto anidado en «Monto base») y los 409 (`student-not-enrolled`, `manual-charge-tax-unavailable`, `inactive-reference`) se muestran como mensaje del formulario. Al aceptar, un diálogo muestra la solicitud pendiente con base, impuesto y total tal como los calculó el servidor, y el foco vuelve a la acción que lo abrió. El navegador no calcula ni redondea ningún importe. La llave `Idempotency-Key` se crea una vez por intento y se reutiliza si la respuesta no llegó.
- **Bandeja.** `/charges/manual-charges` («Solicitudes de cargos manuales»; su entrada del menú se llama «Cargos manuales», con `charges:read`, porque el nombre largo no cabía en el menú lateral): filtro por estado, orden, página y estado en la URL, todo en el servidor. El detalle (`/charges/manual-charges/{id}`) muestra solicitante (la cuenta, o «Usted»), motivo, importes, vencimiento, vigencia y decisión.
- **Decidir.** «Aprobar» y «Rechazar» (el rechazo pide el motivo de 20 a 500 caracteres) solo se ofrecen con `charges:approve`, sobre una solicitud pendiente y a quien no la solicitó. Es solo presentación: si el servidor responde 403 `self-approval-forbidden`, 409 `approval-expired`, 409 `manual-charge-already-decided` o 409 `manual-charge-terms-changed`, el diálogo lo dice con su texto. Nada es optimista: tras aprobar se vuelven a leer las solicitudes, todas las listas de cargos de estudiantes y todos los estados de cuenta.
- **Pendiente.** El saldo y los indicadores del tablero todavía no tienen consulta propia; cuando existan, se invalidan en la aprobación (`use-manual-charge-queries.ts`).
- **Simulador y prueba de recorrido.** `e2e/mock-api/manual-charges-model.ts` y el recorrido `charges-manual-charges.e2e.ts` (la solicitud la hace la cuenta de la sesión; la que aprueba es una solicitud sembrada de otra cuenta, porque la sesión simulada es una sola).
