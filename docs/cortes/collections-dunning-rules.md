# Corte: reglas de mora (collections)

Primer corte de F6 (`docs/09-roadmap-y-fases.md`, entregables 1 y 3, en su versión más delgada). Rama `feat/collections-dunning-rules`
(backend) y `feat/collections-dunning-rules-screens` (pantallas).

> **Aprobación del propietario, 2026-12-31:** «si, la apruebo como esta», a la propuesta que se resume en las reglas S1 a S7 de
> este documento. Los supuestos A1 a A3 los fijó el desarrollo dentro de lo aprobado y el propietario puede corregirlos.

## Objetivo

Configurar la regla de recargo por mora de la institución con doble control y **simular** su cálculo, línea por línea, para los
cargos vencidos de un estudiante. Este corte **no aplica ningún recargo**: no escribe en el libro mayor, no crea cargos y no
calcula impuestos. «Configura la regla y simula el cálculo con su desglose, y no aplica ningún recargo.»

## Fuera de alcance

- Aplicar el recargo: crear el cargo o el asiento de mora, su impuesto sobre ventas y su factura. «Impuesto sobre ventas: queda
  fuera de este corte. Si el recargo lleva ISV o necesita factura, se lo preguntamos al contador.» (S7)
- Mora sobre mora (`compounds`), reglas por concepto (`appliesToConceptIds`), suspensión por promesa de pago
  (`suspendedByActivePromise`), nombre de la regla, escalamiento de avisos, casos de cobranza y promesas de pago.
- Una cola o tarea en segundo plano: la simulación se calcula al pedirla.
- Pantallas: son la tarea T2 (`odd/tasks/collections-dunning-rules.md`); este documento las describe y se completa cuando se
  construyan.

## Modelo y reglas

Reglas aprobadas (S1 a S7), con las invariantes INV-49 a INV-54 de `docs/02-modelo-de-dominio.md` §5.6:

- **S1. Unidad y base.** «Por cargo vencido. Cada cargo vencido genera su propio recargo; no se calcula sobre el saldo total de
  la cuenta.» «Base: el saldo pendiente del cargo en la fecha de corte, después de los pagos parciales.» El saldo pendiente es el
  total del cargo menos lo cubierto por pagos no revertidos y por ajustes aprobados a favor del estudiante, nunca negativo; se
  deriva cada vez y no se guarda (regla 4 de `CLAUDE.md`). Un cargo sin saldo no tiene recargo y no se lista.
- **S2. Recargo.** «Un monto fijo o un porcentaje de esa base, aplicado una sola vez cuando terminan los días de gracia.»
  «Sin mora sobre mora en este corte.» «Tope: un monto máximo por cargo.»
- **S3. Fechas y redondeo.** «Días de gracia: días calendario contados desde el vencimiento, con la fecha de Honduras.»
  «Redondeo: el cálculo se hace con cuatro decimales y el recargo se redondea una sola vez a dos, con la mitad hacia arriba.»
- **S4. Exenciones.** «Las becas que la regla marque como exentas no pagan recargo.»
- **S5. Vigencia.** «Una regla activa por institución, con fecha de inicio de vigencia.»
- **S6. Doble control.** «La regla la registra quien tenga el permiso nuevo `collections:configure` (Administrador y Super
  Administrador).» «La activa otra persona, con el permiso `collections:approve` que ya existe.»

Supuestos del desarrollo (A1 a A3):

- **A1.** La simulación es de un estudiante a una fecha de corte (por defecto hoy en Honduras), contra la regla activa o una
  pendiente que se indica. Lista cada cargo con saldo pendiente y vencimiento anterior al corte. No guarda nada.
- **A2.** Activar una regla cuyo inicio es posterior al de la vigente cierra a la vigente el día anterior. Una regla nunca se edita
  ni se borra; una pendiente se puede descartar.
- **A3.** El monto fijo y el tope están en la moneda de la regla (una sola por regla); un cargo en otra moneda se muestra como no
  aplicable y nunca se convierte.

Datos de la regla (`DunningRule`): días de gracia (0 a 365), tipo (`fixed` o `percentage`), monto fijo o porcentaje (mayor que 0
y hasta 100, hasta cuatro decimales), tope por cargo (obligatorio, mayor que 0), moneda (`HNL` o `USD`), becas exentas (hasta 50),
inicio de vigencia, estado `pending | active | closed | discarded`, quién la registró y quién la activó. El monto fijo y el tope son
centavos enteros de la moneda.

Cálculo (`LateFeeCalculation`, dominio puro, sin reloj):

1. No está vencido si el vencimiento no es anterior al corte (un cargo que vence el día de corte no está vencido): no se lista.
2. Sin saldo pendiente: no se lista.
3. Moneda distinta de la de la regla: `other_currency`, sin recargo.
4. El estudiante tiene una beca exenta de la regla (aprobada, vigente el día de corte, de una beca activa): `exempt`, sin recargo.
5. Días de atraso = días calendario entre el vencimiento y el corte. Si son menores o iguales que los días de gracia: `in_grace`.
   El último día sin recargo es el vencimiento más los días de gracia; **el recargo empieza el día siguiente**. Con cero días de
   gracia empieza el día siguiente al vencimiento y nunca el día del vencimiento.
6. `fee`: recargo bruto = el monto fijo, o la base por el porcentaje a cuatro decimales (`HALF_UP`, la escala de `Money`); el
   tope lo limita (`capApplied`); y el resultado se redondea **una sola vez** a centavos, `HALF_UP`.

El orden de precedencia es el de la lista. Cada línea trae el saldo base, los días de atraso, el fin de la gracia, el recargo
antes del tope con cuatro decimales, el tope, si el tope lo limitó, el recargo final y las becas que eximen. El total es la suma
exacta de los recargos (centavos) en la moneda de la regla.

## API

Rutas bajo `/api/v1/collections`. Escrituras de configuración sin `Idempotency-Key` (el precedente de los rangos CAI): no mueven
dinero y repetirlas la rechaza el estado. Paginación por página y tamaño (hasta 200), orden y filtro en el servidor.

| Método y ruta | Permiso |
|---|---|
| `GET /api/v1/collections/dunning-rules` (paginado, filtro por estado, orden `validFrom` o `createdAt`) | `collections:read` |
| `GET /api/v1/collections/dunning-rules/{id}` | `collections:read` |
| `POST /api/v1/collections/dunning-rules` | `collections:configure` |
| `POST /api/v1/collections/dunning-rules/{id}/activation` | `collections:approve` |
| `POST /api/v1/collections/dunning-rules/{id}/discard` | `collections:configure` |
| `GET /api/v1/collections/dunning-simulation?studentId=&cutoffDate=&ruleId=` | `collections:read` |

Los importes viajan como `{ amount, currency }` en cadena, redondeados por el servidor a centavos; el único valor con cuatro
decimales es el recargo antes del tope de cada línea (`rawFee`), que explica el cálculo y no es un monto que se cobre. Errores:
`validation-failed` (400), `self-approval-forbidden` (403), `resource-not-found` (404), `invalid-dunning-rule-state`,
`dunning-rule-active-exists`, `dunning-rule-start-passed`, `dunning-rule-start-not-after-active` y `no-active-dunning-rule` (409).
Otra institución recibe 404.

Auditoría, en la misma transacción: `collections.dunning-rule.registered|activated|closed|discarded` y
`collections.dunning-simulation.run`. La simulación lee las finanzas de un menor, así que se audita: quién, qué estudiante, qué
regla, qué día de corte, cuántas líneas y el total, sin nombres ni documentos.

## Pantallas (T2)

Módulo «Cobranza», `/cobranza/reglas` (`docs/ui-ux/04`): listado de reglas con estado y vigencia, formulario de registro, acciones
«Activar» y «Descartar» (a quien tiene permiso, y «Activar» nunca a quien registró la regla) y una vista de simulación con el
desglose por cargo. Estados de carga, vacío, error y éxito, AA. Se completa cuando se construyan.

## Casos límite probados

- Gracia: último día de gracia, el día siguiente, cero días de gracia, vencimiento el día de corte, febrero bisiesto y fin de mes.
- Saldo: cero, pagado de más, `0.01`, pago parcial y ajuste aprobado.
- Redondeo `HALF_UP`: `0.005`, `0.0049`, `0.015`, `0.025`, `5.025` y un porcentaje con cuatro decimales.
- Tope: fijo mayor que el tope, porcentaje mayor que el tope, igual al tope y menor.
- Beca exenta: aplica a todos los cargos vencidos del estudiante; una beca que la regla no exime no cuenta.
- Moneda distinta: no aplicable, sin conversión.
- Propiedades (jqwik): el recargo nunca es negativo ni mayor que el tope, siempre es de centavos enteros, solo existe para un
  cargo vencido con saldo y pasada la gracia, y un corte posterior no lo cambia.
- Doble control: el registrante no activa (dominio y `CHECK` de la base); dos activaciones simultáneas, una gana.
- Aislamiento por institución (RLS): una institución no lee, simula ni activa las reglas ni los estudiantes de otra.
- Permisos: el Cajero y Contabilidad no configuran (403); el Auditor solo lee.

## Criterio de aceptación

- El Administrador registra una regla y el Super Administrador (otra persona) la activa; quien la registró no puede (403).
- Al activar una regla nueva, la vigente queda cerrada el día anterior y hay una sola activa.
- La simulación de un estudiante con pagos parciales muestra, línea por línea, saldo, días de atraso, fin de la gracia, recargo
  antes del tope, tope y recargo final, y un total; no crea ningún cargo ni asiento.
- La base rechaza la edición y el borrado de una regla.

## Construido (T1, backend)

- Permiso nuevo `collections:configure` (catálogo de 92 a 93), concedido al Administrador y al Super Administrador (por
  construcción); nota fechada 2026-12-31 en `docs/03-seguridad.md` §5.2 con la letra **G** para `collections`.
- Migración `V57__create_collections_dunning_rules.sql`: `collections_dunning_rule` (clave `(institution_id, id)`, importes
  `NUMERIC(14,4)` con la moneda al lado, `CHECK` de rangos, tipo y estado coherentes) y `collections_dunning_rule_exemption`
  (solo inserción, con llaves foráneas a la regla y a `scholarships_scholarship`). Doble control con
  `CHECK (activated_by IS NULL OR activated_by <> registered_by)`, índice único parcial `collections_dunning_rule_one_active_uq`,
  disparador que rechaza el borrado, el vaciado y todo cambio de los términos y solo admite `pending → active | discarded` y
  `active → closed`, RLS habilitada y forzada, `UPDATE` solo sobre las columnas del ciclo de vida.
- Dominio (`collections.domain`, sin framework): `DunningRule`, `LateFeeCalculation`, `ChargeBalance`, `LateFeeLine`,
  `LateFeeSimulation`, `CollectionsCalendar` (el día de `America/Tegucigalpa`) y los errores de dominio.
- Aplicación: `ManageDunningRules` (registrar, activar, descartar, listar, detalle) y `SimulateLateFees`, con puertos
  `DunningRuleRepository`, `StudentBalanceReader` y `ScholarshipExemptionReader`. Toda escritura corre en el componente
  transaccional compartido y audita en la misma transacción.
- Dependencias entre módulos solo por API pública: `payments.application.api.OutstandingCharges` (nuevo, lectura de total, pagado y
  ajustado por cargo, con la misma lectura que usa la asignación de un pago) y `scholarships.application.api.ScholarshipExemptions`
  (nuevo, códigos de becas y becas que tiene un estudiante un día). Ningún dominio de otro módulo se importa.
- Infraestructura: `JooqDunningRuleRepository` y `CollectionsWrites` (traduce por `SQLState` y nombre de restricción), adaptadores
  de las dos APIs y el cableado `CollectionsConfiguration` y `CollectionsWebConfiguration`, registrados solo en `AdminApplication`.
- Web: `DunningRuleController` con las seis rutas, DTO explícitos, validación Jakarta, `x-required-permission` por operación.

## Decisiones y supuestos

- **Tope obligatorio.** Todo recargo tiene tope (S2 lo nombra y un recargo sin límite es un riesgo para el cobro). El propietario
  puede pedir un tope opcional.
- **Sin límite por saldo.** El recargo no se limita al saldo pendiente: el propietario no aprobó esa regla, y un monto fijo mayor
  que el saldo sí se simula tal cual. Pregunta abierta para el propietario.
- **El recargo empieza el día siguiente al último día de gracia**, y con cero días de gracia el día siguiente al vencimiento.
- **Cuatro decimales y luego centavos.** El recargo bruto de un porcentaje se calcula al redondeo de `Money` (cuatro decimales,
  `HALF_UP`) y se redondea una sola vez a centavos después del tope, que es la lectura literal de S3. En el caso extremo de un
  producto exacto de `x.xx4995…` el redondeo a cuatro decimales lo sube a `x.xx5000` y de ahí a `x.xx+0.01`, que difiere en un
  centavo de redondear una sola vez el producto exacto (`Money.percentageToMinorUnit`); es un caso de millonésimas que se
  documenta y que el propietario puede decidir.
- **La base es el saldo de ahora.** Los pagos se leen tal como están al simular, así que el corte no puede ser anterior a hoy
  (`validation-failed`): uno pasado emparejaría el saldo de hoy con un día pasado. Un corte futuro responde «si no se paga nada más
  hasta entonces».
- **Moneda de la regla = moneda del tope.** Un monto fijo en otra moneda se rechaza. Se aceptan `HNL` y `USD` (A3 dice HNL; los
  cargos en otra moneda son «no aplicable»).
- **Inicio de vigencia.** Al registrar y al activar, el inicio no puede ser anterior a hoy en Honduras (`dunning-rule-start-passed`
  al activar). Al activar, el inicio debe ser posterior al de la vigente (`dunning-rule-start-not-after-active`). Con una regla
  futura activada, la vigente queda cerrada el día anterior al inicio de la nueva. La nueva figura como activa desde que se aprueba,
  pero la simulación usa la regla que rige el día de corte: hasta el día anterior al inicio, la cerrada; desde el inicio, la nueva.
  Si no había regla vigente, antes del inicio no hay regla que rija.
- **Descartar** lo hace quien tiene `collections:configure`, no el aprobador: quien discrepa deja la regla pendiente, que no tiene
  efecto alguno porque nada se aplica.
- **Exención.** Una beca exenta cuenta cuando el estudiante tiene un otorgamiento aprobado, con vigencia que incluye el día de
  corte, de una beca activa. Los descuentos no cuentan: S4 habla de becas.
- **Sin `Idempotency-Key`** en las escrituras de configuración (el precedente de los rangos CAI): no mueven dinero.
- **Cambios fuera del módulo, mínimos y aditivos:** la API `OutstandingCharges` y su bean en `payments`, la API
  `ScholarshipExemptions`, su adaptador y su bean en `scholarships`, y las listas fijas de las pruebas de rutas, procesos y
  permisos (`PermissionMatrixParityTest` ya lee la letra **G** de forma genérica).
