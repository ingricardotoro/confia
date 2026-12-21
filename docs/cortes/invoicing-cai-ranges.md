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
  `pending`. Activarlo exige `invoicing:approve-configuration`, que solo tiene el Super Administrador (el aprobador de la
  configuración fiscal en §5.3; decisión del propietario del 2026-12-19), y una persona distinta de quien lo registró.
- A lo sumo un rango `active` por institución, establecimiento, punto de emisión y tipo de documento.
- Dos rangos de la misma combinación no se solapan (supuesto, pendiente de validar con el contador).
- Suspender (`pending` o `active` → `suspended`) exige `invoicing:approve` y un motivo. No hay reactivación en este corte, y
  los números de un rango suspendido no se pueden volver a registrar, porque siguen contando para el solapamiento: para seguir
  emitiendo hace falta una autorización nueva del SAR con otros números. Corregido el 2026-12-21 (decisión del propietario:
  «corrije el texto»): la interfaz y la API decían que un rango suspendido se registraba de nuevo, lo que la base rechaza.
- Vencido: si hoy en Honduras es posterior a `issuance_deadline`, el rango se muestra `expired` y no se puede activar.
- Niveles de alerta provisionales (`docs/04` §5):
  - por consumo: 70 % informativo, 85 % advertencia, 95 % crítico;
  - por días restantes: 60, 30 y 15.
  
  Se calculan al leer el rango.

## API (`invoicing:configure`, `invoicing:approve-configuration`, `invoicing:approve`, `invoicing:read`)

| Método y ruta | Permiso |
|---|---|
| `GET /api/v1/invoicing/cai-ranges` (paginado, filtro por estado) | `invoicing:read` |
| `GET /api/v1/invoicing/cai-ranges/{id}` | `invoicing:read` |
| `POST /api/v1/invoicing/cai-ranges` | `invoicing:configure` |
| `POST /api/v1/invoicing/cai-ranges/{id}/activation` | `invoicing:approve-configuration` |
| `POST /api/v1/invoicing/cai-ranges/{id}/suspension` | `invoicing:approve` |

Cada escritura se audita (`invoicing.cai-range.registered|activated|suspended`). Otra institución recibe 404.

## Pantallas (admin-web)

Entrada «Rangos CAI» en el módulo Configuración:
- un listado con barra de consumo, días restantes y nivel;
- una pantalla de registro (`/invoicing/cai-ranges/new`) con el formulario;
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
- Otro Super Administrador lo activa; quien lo registró no puede, y el Administrador y Contabilidad tampoco (403).
- El listado muestra el consumo y los días restantes calculados con el día de Honduras.
- La base rechaza la edición y el borrado.

## Construido (backend)

- Migración `V51__create_invoicing_cai_range.sql`: tabla `invoicing_cai_range` con clave primaria `(institution_id, id)`,
  estado y tipo de documento como `CHECK` sobre texto (sin enumeraciones de Postgres), `CHECK` de límites
  (`range_from > 0`, `range_to >= range_from`, `range_to <= 9007199254740991`), `current_number` entre `range_from - 1` y
  `range_to`, fecha límite posterior a la autorización y ventana 2000-01-01…2100-12-31. RLS habilitada y forzada.
- Doble control en la base: `CHECK (activated_by IS NULL OR activated_by <> registered_by)`, además de la regla del dominio.
- Dos reglas que la base garantiza para que dos solicitudes concurrentes no ganen a la vez: un rango activo por combinación
  (índice único parcial `invoicing_cai_range_one_active_uq`) y ningún solape de números entre rangos de la misma combinación
  y cualquier estado (`EXCLUDE USING gist` sobre `int8range(range_from, range_to, '[]')`, `invoicing_cai_range_overlap_excl`;
  `btree_gist` ya estaba instalada).
- Inmutabilidad: un disparador rechaza todo `DELETE` y todo `TRUNCATE`, y cualquier cambio del CAI, el tipo, los códigos, los límites, las
  fechas, quién registró, la institución y la creación, también al dueño del esquema (`REVOKE ALL ... FROM PUBLIC` sobre la
  función). Una fila nace `pending`, sin consumo (`current_number = range_from - 1`) y en la versión cero, así que ni un
  `INSERT` directo se salta el control dual. Después solo admite el ciclo de vida: `pending → active | suspended`,
  `active → suspended | exhausted | expired`, y un `current_number`, una `version` y un `updated_at` que nunca retroceden.
  El rol de la aplicación tiene `SELECT, INSERT` y `UPDATE (status, activated_by,
  activated_at, suspended_by, suspended_at, suspension_reason, version, updated_at)`: **no** puede escribir `current_number`
  (lo concede el corte de emisión). `confia_readonly` solo lee; `confia_portal_app` no tiene permiso alguno.
- Cuerpo del registro: `rangeFrom` y `rangeTo` solo se aceptan como enteros JSON; una fracción (`1.9`, `1.0`), un
  exponente, un texto (`"21"`) o un booleano responden `400 validation-failed` en lugar de convertirse en silencio.
- Dominio (`invoicing.domain`, sin framework): `CaiRange` (registrar, activar, suspender, estado mostrado y consumo),
  `FiscalDocumentType`, `CaiRangeStatus`, `AlertLevel`, `AlertThresholds` (valor que se inyecta; los 70/85/95 y 60/30/15
  provisionales viven solo en `AlertThresholds.provisional()`), `Consumption` y `FiscalCalendar` (el día de
  `America/Tegucigalpa`).
- Aplicación: `ManageCaiRanges` (registrar, activar, suspender, listar, detalle) con `CaiRangeRepository` como puerto.
  Toda escritura corre en el componente transaccional compartido y audita en la misma transacción
  (`invoicing.cai-range.registered|activated|suspended`, con estado antes y después; la activación nombra al activador como
  aprobador y al registrante en el estado posterior; la suspensión lleva el motivo en `reason`). Activar y suspender toman
  `SELECT ... FOR UPDATE` sobre el rango.
- Infraestructura: `JooqCaiRangeRepository` (solo inserta y mueve el ciclo de vida; sin borrado ni escritura de lo autorizado)
  e `InvoicingWrites`, que traduce por `SQLState` y nombre de restricción la violación del índice único parcial y de la
  exclusión a `cai-range-active-exists` y `cai-range-overlap`. Cableado explícito en `InvoicingConfiguration` e
  `InvoicingWebConfiguration`, registrados solo en `AdminApplication`.
- Web: `CaiRangeController` con las cinco rutas de `/api/v1/invoicing/cai-ranges`; permisos en `PermissionedEndpoints`
  (`invoicing:read`, `invoicing:configure`, `invoicing:approve-configuration` para activar, `invoicing:approve` para
  suspender) y `x-required-permission` en cada operación.

### Decisiones y supuestos

- **Estado mostrado.** Un rango `pending` o `active` cuya fecha límite quedó atrás en Honduras se muestra `expired` aunque en
  la base siga `pending` o `active`; el filtro `status` de la lista usa el estado mostrado. El estado `expired` almacenado y
  `exhausted` los escribe el corte de emisión. El día de la fecha límite todavía es válido (`hoy > límite` vence).
- **Niveles.** Se comparan con enteros exactos (`consumidos × 100` contra `umbral × total`), nunca con el porcentaje
  redondeado de la pantalla, así 69,996 % no sube a «informativo». El porcentaje se entrega como texto con dos decimales,
  `HALF_UP`. Solo un rango `pending` o `active` y no vencido genera nivel; uno suspendido, agotado o vencido ya está bloqueado
  y devuelve `none`. `daysRemaining` es 0 el día límite y nunca negativo.
- **Umbrales provisionales** (`docs/04` §5, PENDIENTE DE VALIDACIÓN): 70/85/95 % y 60/30/15 días, nivel por cada eje y nivel
  general como el mayor. Fijos para todas las instituciones en este corte; la configuración por institución es del corte
  siguiente.
- **Límite superior de la numeración.** `range_to <= 9007199254740991` (el mayor entero que un navegador lee sin perder un
  dígito), porque el contrato viaja los límites como números JSON. No es una regla fiscal.
- **Formatos provisionales** (PENDIENTE DE VALIDACIÓN, riesgo R02): CAI de letras, dígitos y guion, 1 a 50; códigos de
  establecimiento y de punto de emisión de letras y dígitos, 1 a 10; tipos `invoice`, `credit_note`, `debit_note`, `receipt`.
- **Solape.** Todo estado bloquea el solape (incluido un rango suspendido), supuesto de la nota pendiente de validar con el
  contador. Un rango de un solo número es válido.
- **Códigos de error.** `cai-range-overlap`, `cai-range-active-exists`, `cai-range-expired` e `invalid-cai-range-state`
  (409). El intento de activar el propio registro reutiliza `self-approval-forbidden` (403), el código que ya usan las demás
  aprobaciones del sistema, en lugar de crear uno `cai-range-self-activation`; la clase de dominio sí es propia
  (`CaiRangeSelfActivationException`). El orden de las comprobaciones al activar es estado, doble control, vencimiento.
- **Sin `Idempotency-Key`**, igual que el catálogo: registrar, activar o suspender un rango no mueve dinero y repetirlo lo
  rechaza el estado o el solape.
- **Motivo de la suspensión.** Obligatorio, sin espacios en los bordes, hasta 500 caracteres y sin caracteres de control;
  queda en la fila y en la columna `reason` de la bitácora. La descripción de la API pide no escribir datos personales.
- **`registeredBy` en la respuesta**, para que la pantalla oculte «Activar» al registrante; el servidor lo rechaza de todos
  modos.
- **Ordenación** de la lista: `issuanceDeadline` (por defecto, el vencimiento más próximo primero), `authorizedOn`,
  `createdAt`. Paginación con tamaño máximo 200 aplicado en el servidor.
- **Cambios de contrato:** cinco rutas nuevas y los esquemas `RegisterCaiRangeRequest`, `SuspendCaiRangeRequest`,
  `CaiRangeResponse` (con `CaiRangeConsumptionResponse`) y `CaiRangePageResponse`.
- **Riesgo aceptado (decisión del propietario, 2026-12-21: «Documentar riesgo»).** El disparador impide que `updated_at`
  retroceda, pero no le pone un límite hacia adelante: quien tenga las credenciales del rol de la aplicación puede escribir
  `updated_at = 'infinity'` en una fila, y desde entonces ningún cambio de su ciclo de vida pasa, ni siquiera el del dueño del
  esquema. No se agrega una guarda: con esas mismas credenciales ya se pueden suspender todos los rangos, con un efecto
  parecido, y la aplicación nunca escribe ese valor (el dominio escribe el instante del reloj o el anterior, el mayor de
  los dos). Si un rango quedara así, corregirlo exige una intervención manual del dueño del esquema sobre el disparador.

## Construido (admin-web)

- Funcionalidad nueva `apps/admin-web/src/features/invoicing`, registrada en `app/features.ts`, con la plantilla de las tasas de impuesto del catálogo:
  contenedores (`CaiRangesContainer`, `CaiRangeRegistrationContainer`, `CaiRangeFormContainer`, `CaiRangeDetailContainer`, `CaiRangeDecisionContainers`),
  presentación en `components/` (`CaiRangesView`, `CaiRangeRegistrationView`, `CaiRangeForm`, `CaiRangeDetailView`, `CaiRangeDecisionDialogs`, `CaiBadges`, `ConsumptionBar`), fábrica de claves
  `caiRangeKeys`, búsqueda de la URL (`page`, `pageSize`, `sort`, `status`) y operaciones en `shared/api/invoicing-operations.ts`.
- Rutas: `/invoicing` redirige a `/invoicing/cai-ranges` (listado), `/invoicing/cai-ranges/new` (registro, que exige `invoicing:configure` como permiso de
  ruta: quien no lo tiene ve «Sin acceso») y `/invoicing/cai-ranges/$caiRangeId` (detalle); el segmento estático `new` gana sobre el identificador. La entrada «Rangos CAI» va en el
  módulo Configuración, después del plan de cuentas, y exige `invoicing:read`; el permiso de ruta cubre todo `/invoicing`, salvo el registro, que declara el suyo.
- Permisos de la interfaz: se añadieron `invoicing:read`, `invoicing:configure`, `invoicing:approve` e `invoicing:approve-configuration` a
  `permission-codes.ts` (los cuatro están publicados como `x-required-permission` en el OpenAPI de administración).
- **Listado.** Paginación, filtro de estado y orden en el servidor (`issuanceDeadline` por defecto, `authorizedOn`, `createdAt`), todo en la URL. Columnas:
  CAI, tipo de documento, códigos de establecimiento y de punto de emisión, rango, estado, barra de consumo con el texto del porcentaje que envía el
  servidor, fecha de autorización, fecha límite, días restantes, nivel de alerta (texto y punto, nunca solo color) y fecha de registro. Estados de carga
  (esqueleto), vacío (con acción para quien puede registrar y «Actualizar la lista» para quien solo lee), sin coincidencias, error con reintento y éxito.
- **Registro.** Pantalla propia (ver la nota fechada 2026-12-21 sobre la pantalla, que reemplaza a la del panel lateral) con `useAccessForm` (TanStack Form) y el esquema generado `RegisterCaiRangeRequest`; solo con `invoicing:configure`. Los límites se
  teclean como texto y se convierten a entero solo si se leen exactos en el navegador (hasta 9007199254740991); no se hace aritmética con ellos. Las dos
  reglas entre campos (último número no menor que el primero; fecha límite posterior a la autorización) se comprueban antes de enviar, comparando, sin
  restar. `cai-range-overlap` se muestra bajo el primer número; los errores de campo de un 400 van bajo su campo.
- **Detalle.** Todos los campos y el consumo (porcentaje, días y los tres niveles) tal como los envía el servidor. «Activar» solo con
  `invoicing:approve-configuration` (el Super Administrador), rango `pending` y cuenta distinta de `registeredBy`; «Suspender» con `invoicing:approve` y rango `pending` o `active`. Activar pide confirmación en un
  diálogo; suspender pide un motivo obligatorio de hasta 500 caracteres, sin espacios en los bordes ni saltos de línea. Tras cada éxito se invalidan y
  releen el detalle y los listados antes de cerrar el diálogo.
- **Problemas.** Se registraron `cai-range-overlap`, `cai-range-active-exists`, `cai-range-expired` e `invalid-cai-range-state` en `problem.ts` y
  `problem-keys.ts`. El clasificador de la funcionalidad (`invoicing-failure.ts`, como `scholarships-failure.ts`) dice `self-approval-forbidden` con un
  texto de los rangos, y deja el clasificador compartido (`resource-failure.ts`) intacto.

> **Nota fechada 2026-12-21 — el registro se abre en un panel lateral y cada campo explica su dato.** Petición del propietario: «si, ayudame a agregar
> esa ayuda, pero ponlo en un icono con tooltips, de igul manera las otras ayudas de ese formulario, otra cambio que deseo en este modulo, es que al crear
> un nuevo registro no se abra un modal, prefiero una seccion emergente como un panel lateral derecho que tome el espacio necesario para el formulario».
> Cómo se construyó:
>
> - **Panel lateral.** `CaiRangeForm` usa el nuevo `ResourceFormSheet` (`shared/resource-screen/components`), que hace para el panel lo que
>   `ResourceFormDialog` hace para el diálogo, con el mismo contrato `ResourceFormView` (resumen de errores, alerta, cuenta regresiva del 429, envío ocupado,
>   cancelar y enviar) y la misma parte compartida (`ResourceFormBody`, `ResourceFormActions`); el diálogo de los demás formularios no cambia. El panel
>   conserva `role="dialog"` y el nombre «Registrar un rango CAI», así que los recorridos y las pruebas que lo buscan por rol y nombre siguen valiendo. Los
>   campos van en una sola columna (`docs/ui-ux/04` §4.2) y el foco inicial cae en el campo CAI, no en el botón de información que lo precede.
> - **Ayuda en dos niveles, «Mixto (Recommended)».** La decisión del propietario sobre el conflicto con el sistema de diseño (un tooltip nunca es el único
>   portador de información esencial): bajo cada campo queda visible solo la regla corta de formato o límite (por ejemplo «Letras y números, hasta 10
>   caracteres; por ejemplo 001.»), asociada al control con `aria-describedby`; la explicación va detrás de un botón de información junto a la etiqueta
>   (`FormField` con `info`), que abre una nota con clic, Enter o Espacio y se cierra con Escape. Los ocho campos la tienen, no solo los dos códigos.
> - **Los dos códigos.** Establecimiento: la sede física registrada ante el SAR; un colegio con una sola sede suele usar 001 y una red usa uno por plantel.
>   Punto de emisión: la caja o terminal que emite los documentos dentro de esa sede; suele ser 001 y una segunda caja usa 002. Ambos aparecen en la
>   autorización del SAR junto a los números autorizados. Las dos notas conservan la advertencia «pendiente de validar» (`docs/04` §2). Los textos viven
>   en `invoicing.caiRanges.form.help` (regla visible) e `invoicing.caiRanges.form.info` (nota) del catálogo es-HN.
> - **Puerta de accesibilidad.** La matriz espera a que termine el deslizamiento del panel antes de analizar y suma el estado `dialog-info-open` (nota
>   abierta sobre el panel). La puerta oculta, para analizar un diálogo, toda parte de la página que no contiene un diálogo, y la nota vive en su propio
>   portal: axe lee el panel con la nota abierta pero no la nota; su contraste lo cubre la puerta de Storybook de `packages/ui`, en los dos temas.

> **Nota fechada 2026-12-21 — el registro es una pantalla propia, no un panel.** Petición del propietario, al ver el panel: «veo el formulario
> grande, mejor , en lugar de ese panel hagamos una nueva pantalla para la reacion.» Esta nota reemplaza lo que la nota anterior dice del panel;
> la ayuda en dos niveles y los textos de los dos códigos siguen igual. Cómo se construyó:
>
> - **Ruta.** `/invoicing/cai-ranges/new` (`INVOICING_PATHS.newCaiRange`), hija del área de facturación como el detalle. Declara `invoicing:configure` en
>   `routePermissions` (gana el prefijo más largo); el caparazón muestra «Sin acceso» a quien teclea la dirección sin el permiso, y el
>   servidor decide de nuevo. Valida la misma búsqueda que el listado (`caiRangesSearch`) para llevarla de ida y vuelta.
> - **Pantalla.** `CaiRangeRegistrationContainer` (decide a dónde va la persona) y `CaiRangeRegistrationView` (encabezado de nivel 2 «Registrar un rango CAI»
>   con su descripción y un enlace de regreso al listado; el nivel 1 es el del área). Reutiliza `CaiRangeFormContainer` y `ResourceFormBody`/`ResourceFormActions`
>   sin reescribir validación, mapeo de errores ni envío. `CaiRangeForm` pone los ocho campos en dos columnas desde el ancho medio (una columna en pantallas
>   angostas), dentro de una tarjeta de ancho máximo `max-w-4xl`, con las acciones «Cancelar» y «Registrar» al pie.
> - **Del listado a la pantalla.** «Registrar rango» es un enlace con el aspecto del botón (`ResourceScreen` admite `createHref`; un clic simple lo resuelve el
>   enrutador y uno con modificador conserva su sentido de navegador), visible solo con `invoicing:configure`. La acción del estado vacío sigue siendo un botón
>   que navega a la misma ruta. El enlace lleva la búsqueda del listado (filtro, orden, página), y «Cancelar» y el enlace de regreso la devuelven.
> - **Tras registrar.** Se abre el detalle del rango nuevo (la respuesta trae su identificador), que dice «Se registró el rango «…». Queda pendiente…» con el
>   mismo aviso del detalle (`ResourceNotice` en la región viva) y el texto `invoicing.caiRanges.form.saved`. La señal viaja en el estado de la entrada del
>   historial, no en la dirección: un enlace compartido nunca repite el aviso, y el detalle reemplaza la entrada sin la señal al llegar, de modo que recargar
>   tampoco lo repite. No encontré otra pantalla que abra un detalle con un aviso, así que solo se reutilizó el aviso del propio detalle.
> - **Foco al llegar.** No se inventó un mecanismo: el caparazón enfoca el encabezado de nivel 1 del área al entrar y las vistas internas (el detalle, por
>   ejemplo) no mueven el foco; la pantalla de registro sigue esa convención.
> - **Retirado.** `ResourceFormSheet` y su prueba, porque ya nadie los usa. `Sheet` sigue en el catálogo de `packages/ui`; `ResourceFormDialog` no cambia.
> - **Puerta y recorridos.** Los estados de la puerta pasan a la ruta `/invoicing/cai-ranges/new` (`form`, `info-open`, `error-summary`, `overlap`), sin
>   `opensDialog`: la nota informativa se analiza ahora con la página completa. Los recorridos abren la pantalla desde el enlace, comprueban la dirección y
>   el detalle al registrar, y que sin el permiso la dirección da «Sin acceso».

### Decisiones y supuestos (admin-web)

- **Barra de consumo.** Un `progress` nativo, con nombre y texto de valor. No hay componente `Progress` en `packages/ui` y la política de contenido de la
  página prohíbe estilos en línea, que una barra con `div` y `width` necesitaría. El navegador lee el texto del servidor como el número que escribe,
  para la barra; no calcula, no redondea ni compara consumos.
- **Cuenta desconocida.** Si la sesión no dice quién es la cuenta, «Activar» se ofrece y responde el servidor (403), como las demás aprobaciones.
- **Sin `Idempotency-Key`**, igual que el backend: no mueve dinero y repetirlo lo rechaza el estado o el solape. El diálogo queda ocupado hasta la
  respuesta y no admite un segundo envío.
- **Razones locales.** El conjunto `FieldReason` de `use-access-form.ts` es cerrado, así que las dos reglas entre campos se devuelven desde el envío como
  errores de campo con razones propias (`range-order`, `deadline-order`) y los formatos del CAI y de los códigos usan el texto genérico con la ayuda del
  campo. Ampliar `FieldReason` daría mensajes más precisos en la validación al salir del campo.
- **Detalle.** Se muestran las cuentas que registraron, activaron y suspendieron por su identificador (no hay consulta de nombres); no se muestran `version`
  ni `updatedAt`.
- **Verificación de accesibilidad.** Las pruebas de componente comprueban nombres, estados y texto de los niveles; la pasada de axe sobre las rutas
  renderizadas es de la puerta de accesibilidad y de los recorridos de extremo a extremo (siguiente sección).

## Construido (e2e)

Todo corre en Chromium sobre la compilación de producción y la **API simulada** de `apps/admin-web/e2e/mock-api`: simula las formas publicadas y solo
las reglas que un recorrido necesita. Las reglas reales (el día de Honduras, la exclusión y el índice único de la base de datos, la inmutabilidad) se
prueban en el backend, no aquí.

- **API simulada** (`invoicing-model.ts`, `invoicing-seed.ts`, con pruebas en `invoicing-model.test.ts`). Las cinco operaciones de
  `/api/v1/invoicing/cai-ranges`, con respuestas comprobadas contra el contrato generado (`CaiRangeResponse`, `CaiRangeConsumptionResponse`,
  `CaiRangePageResponse`). Repite lo que el servidor decide: nace `pending` y a nombre de la sesión; el solape de números del mismo establecimiento,
  punto de emisión y tipo de documento, con cualquier estado, es `cai-range-overlap`; activar se decide en el orden del servidor (estado, doble control,
  fecha límite, único activo) con `invalid-cai-range-state`, `self-approval-forbidden` (403), `cai-range-expired` y `cai-range-active-exists`; suspender
  exige un motivo de hasta 500 caracteres sin caracteres de control y no tiene regreso; listar pagina, ordena (por defecto la fecha límite más próxima) y
  filtra por estado en el «servidor». El porcentaje, los días restantes y los tres niveles son **valores fijos de la semilla**: el simulador no hace
  cálculo de calendario y el navegador nunca los calcula; solo los totales salen de los números del rango.
- **Preajustes del simulador:** `invoicing-empty`, `invoicing-forbidden` (toda escritura responde 403) e `invoicing-server-error` (las tres primeras
  lecturas fallan). El rol `role-auditor` ya existente sirve para quien solo lee.
- **Semilla** (datos ficticios): seis rangos: pendiente de otra cuenta; activo al 70 % (102 días, alerta informativa); activo al 95 % con 12 días (alerta
  crítica); suspendido con motivo; vencido; y un pendiente que choca con el activo (misma combinación, números distintos).
- **Recorrido `invoicing-cai-ranges-dual-control.e2e.ts`** (criterio de aceptación): el listado muestra consumo, días restantes, estado y nivel y se
  ordena por la fecha límite más próxima; Contabilidad registra un rango, se abre su detalle con el aviso de que quedó pendiente y el listado lo muestra `Pendiente`; quien lo registró no ve «Activar» (sí «Suspender»); un rango
  que registró otra cuenta se activa desde su detalle, y el listado y el detalle lo muestran `Activo` con su consumo y sus días; la suspensión pide
  primero el motivo, lo guarda, y deja el rango sin acciones. Con axe en el listado, el formulario, el diálogo de activación y el detalle.
- **Recorrido `invoicing-cai-ranges-states.e2e.ts`:** el solape se dice bajo el primer número y la pantalla de registro conserva lo escrito; luego se guarda con
  números libres; un rango de un solo número es válido y el mismo rango en otro tipo de documento no solapa; último número antes del primero y fecha
  límite no posterior a la autorización se rechazan antes de enviar; el formulario vacío no envía nada; un segundo rango activo se rechaza en el diálogo;
  vencido y suspendido no ofrecen decisiones; el detalle al 95 % escribe el nivel crítico; 403 en registrar y activar; quien solo lee no ve «Registrar rango»,
  «Activar» ni «Suspender», y la dirección del registro le da «Sin acceso»; estados vacío, de error con reintento, sin coincidencias con el filtro (que viaja en la dirección y en la petición) y de un
  rango inexistente.
- **Puerta de accesibilidad (ADR-0028).** `a11y-matrix.ts` suma 16 combinaciones (el listado listo, con el formulario vacío, con el resumen de errores y con
  el solape, sin coincidencias, vacío y con error de carga; el detalle de un rango pendiente con las dos decisiones, el error del motivo y el rechazo del
  segundo activo, y los detalles al 95 %, suspendido, vencido y con error de carga), cada una en los dos temas.
- **Fuera del e2e:** el rechazo del propio registrante (403 `self-approval-forbidden`) no se puede provocar desde la pantalla, que oculta «Activar»; lo
  prueban el simulador, las pruebas de componente y el backend. El estado de carga no tiene recorrido propio, igual que las tasas de impuesto.
