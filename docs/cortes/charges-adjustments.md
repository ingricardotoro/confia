# Corte: ajustes administrativos a favor del estudiante (charges, corte 4b)

Fase F3, entregable 10: «Ajustes administrativos con motivo y aprobador distinto del solicitante». Sigue al corte 4a
(`docs/cortes/charges-manual-charges.md`) y reutiliza su flujo de solicitud y decisión. Entrega: backend y contrato en un PR,
pantallas en otro.

## Objetivo

Que un administrador solicite reducir lo que se debe de un cargo concreto (un cobro de más, un error de captura) sin anularlo, con
motivo escrito, y que el Super Administrador lo apruebe antes de que toque el libro mayor.

## Reglas e invariantes

- **Solo a favor y sobre un cargo.** El ajuste reduce el saldo pendiente de un cargo no anulado; nunca aumenta una deuda (eso es
  un cargo manual) ni es un cargo negativo (INV-08). Monto mayor que cero, en la moneda del cargo (INV-06) y en su escala menor,
  hasta el saldo pendiente del cargo a la fecha de la solicitud y otra vez bajo bloqueo al aprobar.
- **Solicitud.** Cargo, monto `{amount, currency}` y motivo de al menos 20 caracteres y hasta 500 (`docs/03-seguridad.md` §5.3;
  adjunto opcional fuera de este corte). Permiso `charges:create`. Pendiente no toca el libro; estado derivado de una tabla de
  decisiones de solo inserción, como el corte 4a.
- **Aprobación.** Permiso `ledger:approve`, que hoy solo tiene el Super Administrador (§5.3: «Ajuste manual en el libro mayor |
  Administrador | Super Administrador»). Aprobador distinto del solicitante: 403 `self-approval-forbidden`, en el caso de uso y por
  disparador. Rechazar exige motivo. Vence a las 72 horas, derivado al leer, sin aviso (409 `approval-expired`).
- **Al aprobar**, en una sola transacción: bloqueo `FOR UPDATE` de la subcuenta del estudiante, relectura del cargo, de su estado
  y de su saldo pendiente; si el cargo se anuló o el monto supera el saldo, 409 `adjustment-exceeds-balance` o
  `charge-not-adjustable`. Asiento `ADJUSTMENT` nuevo (INV-01, INV-03, INV-04): débito a la cuenta de ajustes (nuevo propósito
  `ADJUSTMENTS` en `charges_posting_account`, configurable por institución) y crédito a cuentas por cobrar del estudiante, con
  motivo de 20 a 500 caracteres como exige el libro (V30). El cargo original no cambia (INV-47).
- **Supuesto contable, a validar con contabilidad:** el ajuste no reversa impuesto; el ajuste fiscal de una factura emitida es
  una nota de crédito (F5). Si el cargo ya se facturó, el ajuste se permite y queda señalado para la nota de crédito.
- **Saldo del cargo** = total − pagos aplicados − beneficios − ajustes aprobados. El estado de cuenta muestra el ajuste como línea
  `ADJUSTMENT`.
- **Idempotencia y auditoría** como el corte 4a: `Idempotency-Key` en solicitar y decidir; acciones
  `charges.adjustment.requested`, `.approved`, `.rejected`, con hash del motivo.

## Endpoints (`/api/v1/charges`)

| Ruta | Permiso | Resultado |
|---|---|---|
| `POST /adjustment-requests` con `Idempotency-Key`, cuerpo `{chargeId, amount, reason}` | `charges:create` | 201 con la solicitud pendiente |
| `GET /adjustment-requests` (`status`, `studentId`, `page`, `size`) y `GET /adjustment-requests/{id}` | `charges:read` | Solicitudes con estado derivado |
| `POST /adjustment-requests/{id}/approve` con `Idempotency-Key` | `ledger:approve` | 200 con la solicitud aprobada y su asiento |
| `POST /adjustment-requests/{id}/reject` con `Idempotency-Key`, cuerpo `{reason}` | `ledger:approve` | 200 con la solicitud rechazada |

## Pantallas

- En los cargos del estudiante, «Solicitar ajuste» sobre un cargo activo con saldo, con monto (hasta el saldo) y motivo.
- Bandeja «Solicitudes de ajuste» con filtro por estado; «Aprobar» y «Rechazar» solo con `ledger:approve` y para quien no solicitó.

## Casos límite

Monto cero, negativo, mayor que el saldo o en otra moneda; cargo anulado, pagado por completo o de otra institución; dos ajustes
pendientes que juntos superan el saldo (el segundo se rechaza al aprobar); pago aplicado entre solicitud y aprobación; aprobar la
propia solicitud; Administrador intenta aprobar (403); doble aprobación concurrente; vencimiento a las 72 horas; cuenta de
ajustes sin configurar (409 `posting-account-missing`).

## Criterio de aceptación

Un administrador solicita un ajuste de L 100.00 sobre un cargo de L 1,500.00; el saldo no cambia. Otro administrador no puede
aprobarlo (403). El Super Administrador lo aprueba: el estado de cuenta muestra la línea de ajuste, el saldo del cargo es
L 1,400.00, el libro cuadra y la bitácora tiene ambos actores.

## Decisiones del propietario (2026-11-30)

- El ajuste es solo a favor del estudiante y sobre un cargo concreto, hasta su saldo.
- Solicita el Administrador (`charges:create`); aprueba solo el Super Administrador (`ledger:approve`), como dice §5.3.
- Las solicitudes pendientes vencen a las 72 horas, sin aviso.

## Lo que se construyó (backend y contrato, PR 4b)

- **Migración V45.** `charges_adjustment_request` y `charges_adjustment_decision`, ambas de solo inserción (sin `UPDATE`, `DELETE` ni
  `TRUNCATE` para nadie, ni siquiera el dueño), con RLS forzada por institución. El estado nunca se guarda: se deriva de la decisión y
  del reloj. Disparadores de la base: quien solicita es la cuenta de la sesión, el cargo existe, no está anulado, es del estudiante
  indicado, está en su moneda y el monto no supera su total; quien decide es la cuenta de la sesión y no es quien solicitó (`self_chk`);
  la decisión llega dentro de las 72 horas y no antes; una aprobación nombra el asiento `ADJUSTMENT` que esa misma transacción de base de
  datos registró para la solicitud (origen `charges`, motivo igual al de la solicitud, creado por el aprobador, un débito a la cuenta de
  ajustes y un crédito a la cuenta por cobrar del estudiante, ambos por el monto pedido), sobre un cargo no anulado y sin que los ajustes
  aprobados del cargo superen su total. Un asiento `ADJUSTMENT` con origen `charges` que ninguna aprobación nombra al terminar la
  transacción no se confirma (disparador diferido sobre `ledger_transaction`). Nuevo propósito `ADJUSTMENTS` en
  `charges_posting_account` (cuenta de tipo `INCOME` o `EXPENSE`, como `BENEFITS`).
- **Saldo del cargo.** `ChargeBalance` ahora deriva `total − pagos aplicados − ajustes aprobados` (nunca por debajo de cero). Se usa en
  la lista de cargos del estudiante (nuevo campo opcional `adjusted` en la respuesta) y en la imputación de pagos
  (`PayableCharges.ActiveCharge.adjusted`, `OpenCharge.pending`). El cargo original no cambia (INV-47). El estado de cuenta, que sale del
  libro, muestra la línea `ADJUSTMENT` con su motivo.
- **Asiento.** Nuevo `LedgerPostingApi.postAdjustment` (tipo `ADJUSTMENT`, motivo obligatorio del libro), por la misma ruta de
  registro que los cargos y dentro de la misma transacción, con el bloqueo `FOR UPDATE` de la subcuenta del estudiante. Se fecha el día
  de la aprobación en `America/Tegucigalpa`, pero nunca antes del primer día del período del cargo.
- **Orden de las comprobaciones al aprobar.** Llave (reproducción), solicitud (404), segunda persona **antes de tomar el bloqueo**,
  bloqueo, llave otra vez, regla de dominio (decidido, vencimiento con el reloj del servidor), relectura del cargo con sus pagos y
  ajustes, cuentas contables, asiento, decisión, bitácora.
- **Rutas.** Cinco rutas bajo `/api/v1/charges/adjustment-requests`; `charges:create` solicita, `charges:read` lee, `ledger:approve`
  decide. `Idempotency-Key` en las tres escrituras, guardada de forma permanente en la solicitud o en la decisión.
- **Bitácora.** `charges.adjustment.requested|approved|rejected`: nunca el texto del motivo, solo su longitud y su SHA-256 en la columna
  `reason` (en la aprobación, el de la solicitud que se asentó; en el rechazo, el del rechazo); la aprobación lleva al aprobador.

### Desviaciones respecto de esta nota

1. **Códigos de error.** Además de `adjustment-exceeds-balance` y `charge-not-adjustable` se agregaron `adjustment-already-decided`
   (doble aprobación; `manual-charge-already-decided` habla de cargos manuales) y `charge-has-adjustments`. La nota dice
   `posting-account-missing` para la cuenta de ajustes sin configurar, pero ese código no existe: se usa el existente
   `409 posting-accounts-incomplete`.
2. **Anular un cargo ajustado.** No estaba en la nota. Un cargo con ajustes aprobados no se anula (`409 charge-has-adjustments`): el
   reverso espejo del cargo acreditaría otra vez lo que el ajuste ya acreditó y dejaría la cuenta por cobrar en negativo.
3. **Cargo facturado.** No existe facturación todavía (F5): no hay señal para la nota de crédito. Queda para F5.
4. **Verificación nocturna de integridad.** Ignora los asientos `ADJUSTMENT` (compara solo `CHARGE` y `REVERSAL`); ampliarla para
   conciliar ajustes queda como seguimiento.
5. **Reutilización de tipos del corte 4a.** El estado, el tipo de decisión y el motivo (`ManualChargeStatus`,
   `ManualChargeDecisionKind`, `ManualChargeReason`) se reutilizan tal cual para los ajustes; conservan el nombre del corte 4a.

## Lo que se construyó (pantallas, PR 4b del frontend)

- **Cliente y modelo.** `shared/api/adjustment-operations.ts` (las cinco operaciones, con `Idempotency-Key` en las tres escrituras), `adjustmentKeys`, ganchos con
  invalidación explícita y sin actualización optimista: solicitar relee las solicitudes; aprobar relee además toda lista de cargos de estudiante y todo
  estado de cuenta; rechazar solo relee las solicitudes. Si el servidor dice que la pantalla quedó desactualizada (`adjustment-already-decided`,
  `approval-expired`, `resource-not-found`, y para `adjustment-exceeds-balance` y `charge-not-adjustable` también los cargos) se releen los datos afectados.
  `adjustment-model.ts` valida con el esquema Zod generado más comprobaciones propias (caracteres y escala del monto, mayor que cero, no mayor que lo pendiente
  que mostró la lista, comparado como texto dígito a dígito sin convertir a número; moneda del cargo; motivo de 20 a 500) y decide quién ve «Aprobar» y
  «Rechazar» (`ledger:approve` y no ser quien solicitó). `adjustment-failure.ts` clasifica los códigos del corte y manda `amount.amount` al campo del monto.
- **Pantallas.** En los cargos del estudiante, «Solicitar ajuste» en la fila de un cargo vigente con saldo pendiente y solo con `charges:create`, con diálogo de monto
  y motivo, diálogo de éxito y el foco de vuelta en el botón de la fila; la lista muestra la nueva columna «Ajustado». Bandeja `/charges/adjustments` (estado,
  orden por fecha o monto y página en la dirección, todo en el servidor) y detalle `/charges/adjustments/$requestId`. Entrada de navegación «Ajustes»
  (`charges:read`); «Solicitudes de ajuste» no cabe en los 240 px de la barra lateral y axe marcaba el enlace como parcialmente tapado, igual que en el corte 4a.
- **Simulador y recorrido.** `e2e/mock-api/adjustments-model.ts` (aprobar baja lo pendiente del cargo y agrega la línea `ADJUSTMENT` al estado de cuenta),
  ganchos `adjust` y `chargeOf` en el modelo de cargos y `postAdjustment` en el del estado de cuenta, y el recorrido `charges-adjustments.e2e.ts` con el criterio
  de aceptación (L 100.00 sobre L 1,500.00 deja L 1,400.00) y axe en la bandeja y el detalle.

### Desviaciones del frontend respecto de esta nota

1. **Cuenta de ajustes en el mapa del libro.** La nota del backend agregó el propósito `ADJUSTMENTS`, pero el mapa de cuentas de cargos de la interfaz no tenía fila
   para configurarlo, y sin esa cuenta toda aprobación fallaba con `posting-accounts-incomplete`. Se agregó la fila «Ajustes a favor del estudiante» (cuenta de
   tipo Ingreso o Gasto sin saldos de estudiantes, como la de becas), que no se exige para completar el mapa. También el cliente generado dejó de compilar el
   simulador del libro hasta incluir ese propósito.
2. **Permiso `ledger:approve`.** Se agregó a la lista de permisos de la interfaz (lo publica el contrato en las rutas de decisión). El Administrador no lo tiene, así que
   no ve «Aprobar» ni «Rechazar»; el servidor decide siempre.
3. **Cargo de L 1,500.00 en el recorrido.** Los cargos sembrados del simulador suman L 1,150.00 o más y no se pueden cambiar sin romper otros recorridos; el escenario
   `adjustments-acceptance` agrega un cargo «Matrícula anual» de L 1,500.00 al estudiante 1 y una solicitud de L 100.00 hecha por otra cuenta. La sesión del
   simulador es una sola cuenta fija, así que «otro administrador» es esa solicitud sembrada, y el 403 `self-approval-forbidden` se prueba con MSW porque la
   interfaz oculta la acción al solicitante.
4. **Dos pruebas de registro** fuera de la superficie habitual (`structure.test.ts`, rutas, navegación) y una de permisos de los cargos del estudiante se
   actualizaron: la acción «Solicitar ajuste» se ofrece con `charges:create`, así que un rol con ese permiso ya tiene columna de acciones.
5. **Diálogos y axe.** Como en el corte 4a, axe corre en el recorrido con ningún diálogo abierto; los diálogos los cubre la puerta de la biblioteca de componentes.
