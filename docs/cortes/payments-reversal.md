# Corte: reverso de pago (payments, corte 2)

Fase F4, entregable 9: «Reverso de pago con motivo y aprobación». Sigue al corte `payments-register`
(`docs/cortes/payments-register.md`) y reutiliza el flujo de solicitud y decisión de los cortes 4a y 4b de cargos
(`docs/cortes/charges-adjustments.md`). Entrega: backend y contrato, luego pantallas, en PR encadenados.

## Objetivo

Que un pago confirmado registrado por error (monto equivocado, estudiante equivocado, cobro duplicado) se deshaga con un asiento de
reverso, con motivo escrito y aprobado por otra persona, de modo que los cargos que pagó vuelvan a quedar abiertos y, si fue en
efectivo, la caja refleje que el dinero no se quedó.

## Reglas e invariantes

- **Solo pagos `confirmed`, siempre completos.** Un pago `declared` se rechaza, no se reversa (`payments-register.md`). No hay
  reverso parcial: un monto equivocado se corrige con el reverso completo y un pago nuevo por el monto correcto (ADR-0007). Un pago
  se reversa como máximo una vez (INV-05).
- **Solicitud.** Pago y motivo de 20 a 500 caracteres. Permiso `payments:void` (Super Administrador, Administrador, Contabilidad;
  el Cajero no puede anular, `docs/03-seguridad.md` regla 4). Pendiente no toca el libro ni la caja. Estado derivado de una tabla de
  decisiones de solo inserción, como los cortes 4a y 4b. Una sola solicitud pendiente por pago; tras un rechazo o un vencimiento se
  puede volver a solicitar.
- **Aprobación.** Permiso `payments:approve` (Super Administrador y Administrador), regla general de `docs/03-seguridad.md`
  §5.3. Aprobador distinto del
  solicitante: 403 `self-approval-forbidden`, en el caso de uso y por disparador. Rechazar exige motivo. Vence a las 72 horas,
  derivado al leer, sin aviso (409 `approval-expired`).
- **Efectivo: solo con la sesión abierta.** Un pago en efectivo se reversa solo mientras la sesión de caja en que se cobró sigue
  `open`. Al aprobar se escribe en esa misma sesión un movimiento de salida nuevo, `PAYMENT_OUT`, por el monto del pago, y el
  esperado baja en lo mismo. El movimiento significa que ese efectivo ya no se cuenta en el cajón: o se devolvió al pagador desde
  el cajón, o nunca entró (un registro duplicado o un monto mal capturado). En los dos casos el conteo del cierre debe coincidir
  con el esperado sin justificar diferencia. Si la sesión ya no está abierta, al solicitar o al aprobar, 409
  `cash-session-not-open`; ese dinero vuelve por reembolso (entregable 8). INV-21 no cambia.
- **Transferencia confirmada:** el reverso refleja el débito a banco; no toca la caja.
- **Al aprobar**, en una sola transacción: bloqueo `FOR UPDATE` de la subcuenta del estudiante (y de la sesión de caja si es
  efectivo), relectura del pago, de su estado y de la sesión; asiento `REVERSAL` que refleja exactamente el asiento del pago (INV-04,
  INV-41), con fecha del día de la aprobación en `America/Tegucigalpa`; el pago pasa a `reversed`; las aplicaciones del pago dejan de
  contar y los cargos que pagó vuelven a quedar con saldo. El motivo del libro es un texto fijo («Payment reversed: see
  payments_payment_reversal»); el motivo escrito vive solo en la solicitud y la bitácora guarda su hash.
- **Aplicaciones.** Las filas de `payments_payment_allocation` siguen siendo de solo inserción. Las de un pago `reversed` no cuentan
  en el saldo del cargo, en la suma que impide aplicar más que el total del cargo ni en la guarda que impide anular un cargo con
  pagos: un cargo cuyo único pago se reversó se puede volver a pagar o anular.
- **Saldo a favor.** Si el pago dejó un remanente como saldo a favor, el reverso lo devuelve con el resto del asiento. Cuando exista
  el entregable 8, un reverso cuyo saldo a favor ya se usó se rechaza.
- **Fiscal:** sin facturas todavía (F5). Cuando existan, el reverso de un pago facturado exige además la nota de crédito.
- **Idempotencia y auditoría** como los cortes 4a y 4b: `Idempotency-Key` en solicitar y decidir; acciones
  `payments.payment.reversal_requested`, `.reversed`, `.reversal_rejected`, con hash del motivo.

## Endpoints (`/api/v1/payments`)

| Ruta | Permiso | Resultado |
|---|---|---|
| `POST /{paymentId}/reversal-requests` con `Idempotency-Key`, cuerpo `{reason}` | `payments:void` | 201 con la solicitud pendiente |
| `GET /reversal-requests` (`status`, `page`, `size`) y `GET /reversal-requests/{id}` | `payments:read` | Solicitudes con estado derivado |
| `POST /reversal-requests/{id}/approve` con `Idempotency-Key` | `payments:approve` | 200 con la solicitud aprobada y su asiento |
| `POST /reversal-requests/{id}/reject` con `Idempotency-Key`, cuerpo `{reason}` | `payments:approve` | 200 con la solicitud rechazada |

El detalle y el listado de pagos muestran el estado `reversed` y la solicitud vigente.

## Pantallas

- En el detalle de un pago confirmado, «Solicitar reverso» con `payments:void`: motivo y la consecuencia escrita (los cargos que
  vuelven a quedar abiertos; en efectivo, que el esperado de la caja baja).
- Bandeja «Reversos de pago» con filtro por estado; «Aprobar» y «Rechazar» solo con `payments:approve` y para quien no solicitó.
  Aprobar usa el diálogo destructivo de fricción F4: motivo visible y escribir `REVERSAR` (`docs/ui-ux/04-patrones-de-interaccion.md`).
  El componente `DestructiveConfirmDialog` se crea en `packages/ui` en este corte.
- El pago reversado se muestra tachado con la etiqueta «Reversado»; nunca se oculta.

## Casos límite

Pago `declared` o `rejected`; pago ya reversado; dos solicitudes pendientes del mismo pago; aprobar la propia solicitud; Cajero
intenta solicitar (403); Contabilidad intenta aprobar (403); doble aprobación concurrente; vencimiento a las 72 horas; efectivo con
la sesión cerrada, en aprobación o conciliada, al solicitar y al aprobar; sesión que se cierra entre solicitud y aprobación; pago que
se aplicó a varios cargos; cargo con un ajuste aprobado; cargo que se vuelve a pagar o se anula después del reverso; pago con
remanente como saldo a favor; otra institución.

## Criterio de aceptación

Un cajero cobra L 1,500.00 en efectivo sobre dos cargos. Un administrador solicita el reverso con motivo; nada cambia. El mismo
administrador no puede aprobarlo (403). Otro administrador lo aprueba escribiendo `REVERSAR`: el pago queda «Reversado», los dos
cargos vuelven a su saldo anterior, el estado de cuenta muestra el pago y su reverso, el esperado de la sesión baja L 1,500.00, el
libro cuadra y la bitácora tiene ambos actores. Con la sesión ya cerrada, la solicitud se rechaza con `cash-session-not-open`.

## Decisiones del propietario (2026-12-08)

- Efectivo: «Solo con sesión abierta». El reverso escribe una salida en la misma sesión; cerrada la sesión, el dinero vuelve por
  reembolso (entregable 8).
- Aprobador: «payments:approve» (Super Administrador y Administrador), distinto del solicitante.

## Lo que se construyó

Pendiente.
