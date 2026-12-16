# Corte experimental: lanzador de módulos y barra de módulo (admin-web)

Propuesta de diseño, no implementada. Rama `feat/admin-web-app-launcher`. Pedido del propietario (2026-12-15): reemplazar el menú
lateral por una pantalla de inicio con iconos de los módulos más globales y, dentro de cada módulo, un menú horizontal superior
cuyos submenús se despliegan al pasar el puntero, con estilos inspirados en las versiones recientes de Odoo y un color primario
ligeramente cambiado. Se construye dentro de `apps/admin-web`, no en un prototipo aparte.

Esta nota es más larga que una página porque es un diseño. Si se adopta, sus decisiones pasan a `docs/ui-ux/07` y a notas fechadas
de `docs/ui-ux/00`, `01` y `04` (sección 5); si se descarta, la rama se cierra sin tocar `main`.

## 1. Usuario, objetivo y contexto

| Aspecto | Declaración |
|---|---|
| Usuario | Personal administrativo: secretaría académica, finanzas, cajeros y supervisión. |
| Objetivo | Llegar a la pantalla de trabajo en uno o dos gestos, viendo solo los módulos que su cuenta permite. |
| Contexto | Escritorio, uso diario y repetitivo, presión de tiempo en ventanilla. Tableta horizontal ocasional. El teléfono es secundario en el panel. |
| Qué le da miedo | No encontrar una pantalla que antes veía en la lista lateral; que el menú se abra o se cierre solo mientras mueve el ratón; perder velocidad. |

Costo asumido: saltar entre módulos cuesta un clic más que hoy (Inicio, luego el módulo). Se compensa con una barra corta, de tres a
cinco elementos, que reemplaza una lista de 25 entradas. Dentro de un módulo, cualquier pantalla queda a un gesto (enlace directo) o a
dos (desplegable).

Este diseño no muestra importes ni datos personales: el lanzador no lee nada del servidor más allá de la sesión que el armazón ya
leyó. Las reglas de dinero y de datos de menores no se ven afectadas.

## 2. Mapa de módulos

Cinco módulos. Las 24 entradas actuales (sin contar Inicio) se reparten sin cambiar su identificador, su ruta, su etiqueta ni su
permiso. "Inicio" deja de ser una entrada de menú y pasa a ser el botón de regreso al lanzador.

Notación: **enlace** es un elemento de la barra que navega; **▾ desplegable** es un disparador que no navega y abre una lista de
enlaces. Profundidad máxima: módulo → elemento de barra → enlace del desplegable.

### 2.1 Comunidad educativa — icono `GraduationCap`

| Elemento de barra | Tipo | Entrada (`id`) | Permiso |
|---|---|---|---|
| Estudiantes | enlace | `students` | `students:read` |
| Matrículas | enlace | `enrollments` | `students:read` |
| Encargados | enlace | `guardians` | `guardians:read` |
| Importaciones | enlace | `imports` | `students:read` |

Cambio respecto de hoy: Importaciones sale de Configuración. Importa estudiantes, encargados y matrículas, y su permiso es
`students:read`: quien la usa trabaja en este módulo.

### 2.2 Cargos — icono `ReceiptText`

| Elemento de barra | Tipo | Entradas (`id`) | Permiso |
|---|---|---|---|
| Cobros | enlace | `charges` | `charges:read` |
| Generación de cargos | enlace | `charges-accrual` | `charges:create` |
| Consultas | ▾ desplegable | Estado de cuenta (`charges-statement`), Cargos del estudiante (`charges-student-charges`), Integridad de cargos (`charges-integrity`) | `charges:read` cada una |
| Correcciones | ▾ desplegable | Cargos manuales (`charges-manual`), Ajustes (`charges-adjustments`) | `charges:read` cada una |

El módulo se llama "Cargos" y no "Cobros" para no repetir el nombre de su primer elemento.

### 2.3 Caja y pagos — icono `Wallet`

| Elemento de barra | Tipo | Entradas (`id`) | Permiso |
|---|---|---|---|
| Cobrar | enlace | `payments-register` | `payments:create` |
| Caja | ▾ desplegable | Mi caja (`cashbox`), Sesiones de caja (`cashbox-sessions`) | `cashbox:create`, `cashbox:read` |
| Pagos | ▾ desplegable | Pagos (`payments`), Reversos de pago (`payments-reversals`) | `payments:read` cada una |

"Cobrar" va primero: es la acción más frecuente del cajero.

### 2.4 Becas y descuentos — icono `BadgePercent`

| Elemento de barra | Tipo | Entradas (`id`) | Permiso |
|---|---|---|---|
| Becas | ▾ desplegable | Becas (`scholarships`), Otorgamientos (`scholarships-awards`) | `scholarships:read` cada una |
| Descuentos | ▾ desplegable | Descuentos (`scholarships-discounts`), Asignaciones de convenio (`scholarships-discount-assignments`) | `scholarships:read` cada una |
| Simulador de cargos | enlace | `scholarships-simulator` | `charges:read` |

El disparador "Becas" y el enlace "Becas" comparten texto pero no rol (botón y enlace); las pruebas y los lectores de pantalla los
distinguen.

### 2.5 Configuración — icono `Settings2`

| Elemento de barra | Tipo | Entrada (`id`) | Permiso |
|---|---|---|---|
| Estructura académica | enlace | `organization` | `organization:read` |
| Catálogo | enlace | `catalog` | `catalog:read` |
| Plan de cuentas | enlace | `ledger` | `ledger:read` |

Catálogo conserva sus pestañas internas (conceptos, listas de precios, tasas); no se convierten en desplegable, porque la regla de
`04` §1.1 resuelve el tercer nivel con pestañas dentro de la pantalla.

### 2.6 Reglas de visibilidad (permisos sin cambios)

1. Una entrada se muestra solo si la sesión tiene su permiso (`can(entry.permission)`), igual que hoy.
2. Un desplegable se muestra solo si conserva al menos una entrada visible. Si conserva **una sola**, se dibuja como enlace directo
   con la etiqueta de esa entrada: nunca un desplegable de un elemento.
3. Un módulo aparece en el lanzador y es alcanzable solo si conserva al menos una entrada visible.
4. La tesela de un módulo lleva a su **primera entrada visible** en el orden de las tablas anteriores (por ejemplo, Caja y pagos lleva
   a Cobrar; a un supervisor sin `payments:create` lo lleva a Mi caja o a Sesiones de caja).
5. Ocultar es cortesía: la guarda de ruta (`routePermissions`) y el servidor siguen decidiendo. Una ruta sin permiso sigue mostrando
   "Sin acceso" (`NoAccess`).
6. **Módulo actual:** el que contiene la entrada cuyo `to` es la coincidencia más larga con la ruta (`isCurrentEntry`). Si ninguna
   coincide (ruta inexistente, página de inicio), no hay módulo actual.

### 2.7 Dónde vive el mapa

Un registro de la aplicación, `apps/admin-web/src/app/navigation-modules.ts`, declara el orden de los módulos, su clave de etiqueta,
su icono y su disposición por `id` de entrada. Las funcionalidades siguen declarando sus entradas en `feature.tsx` (ruta, etiqueta,
permiso); el campo `group` y `NAVIGATION_GROUP_ORDER` desaparecen. Una prueba exige que cada entrada registrada pertenezca a
exactamente un módulo y que el registro no nombre un `id` inexistente.

## 3. Flujos

### F1. Entrar a un módulo

1. La persona inicia sesión y llega a `/` (Inicio): ve el lanzador con las teselas de sus módulos.
2. Activa una tesela (clic, toque, o Enter con el foco en ella).
3. Llega a la primera entrada visible del módulo; la barra superior muestra el nombre del módulo y sus elementos.

### F2. Cambiar de pantalla dentro del módulo

1. Con el puntero sobre un disparador ▾ durante 150 ms, se abre su desplegable (o con Enter, Espacio o Flecha abajo).
2. Activa un enlace: navega, el desplegable se cierra y el elemento de barra que lo contiene queda marcado como actual.

### F3. Volver al lanzador

1. Activa "Inicio" (primer elemento de la barra, siempre visible).

### Caminos alternos

| Caso | Comportamiento |
|---|---|
| Sin módulos (la cuenta no tiene ningún permiso de lectura) | El lanzador muestra el estado vacío (sección 6). La barra solo tiene Inicio y la cuenta. |
| Error al leer la sesión | Sin cambios: `SignedInPage` en estado de error con "Reintentar". El lanzador no tiene lectura propia. |
| Sin permiso para la ruta (enlace directo o marcador) | `NoAccess` como hoy. La barra muestra el módulo de esa ruta si la persona ve al menos una entrada de él; si no, muestra el nombre del producto sin elementos. |
| Ruta inexistente | Página de ruta no encontrada existente; la barra muestra el nombre del producto, sin módulo actual. |
| Enlace directo a una pantalla interna (por ejemplo, el detalle de un estudiante) | El módulo actual se deriva de la ruta (regla 2.6.6); no hace falta pasar por el lanzador. |
| Cancelación a mitad | El puntero sale del disparador y del panel durante 300 ms, o se pulsa Esc, o se hace clic fuera: el panel se cierra sin navegar. |
| Operación duplicada | No aplica: solo navegación. Un doble clic en una tesela o un enlace navega una vez (la misma ruta). |
| Falla el cierre de sesión | El aviso destructivo existente (`signedIn.signOutFailed`) se muestra en una franja bajo la barra, no dentro de ella; el botón pasa a "Reintentar cierre de sesión". |
| Pantalla angosta (< 1024 px) | Los elementos del módulo pasan a un panel desplegable "Menú" (sección 4.3). |

## 4. Wireframes en texto

### 4.1 Inicio: lanzador (≥ 1024 px)

```
+------------------------------------------------------------------------------------------+
| [Saltar al contenido]  (solo visible con foco)                                           |
+------------------------------------------------------------------------------------------+
| BARRA DE MÓDULO  h-12 (48 px)  bg module-bar-bg                    <header> + <nav>      |
| [⊞ Inicio]* | CONFIA                                                   [Cerrar sesión]  |
|  * aria-current="page"     (contexto: nombre del producto)          (grupo "Su cuenta")  |
+------------------------------------------------------------------------------------------+
| MAIN #contenido  bg-bg-canvas                                                            |
|                                                                                          |
|          Inicio                                         (H1, PageHeader)                 |
|          Elija un módulo para empezar.                  (descripción)                    |
|                                                                                          |
|          <nav aria-label="Módulos">  contenedor centrado, máx. 768 px                    |
|          +---------+  +---------+  +---------+  +---------+  +---------+                 |
|          | +-----+ |  | +-----+ |  | +-----+ |  | +-----+ |  | +-----+ |                 |
|          | | ico | |  | | ico | |  | | ico | |  | | ico | |  | | ico | |   caja 64x64    |
|          | +-----+ |  | +-----+ |  | +-----+ |  | +-----+ |  | +-----+ |   radius-xl     |
|          |Comunidad|  | Cargos  |  | Caja y  |  |Becas y  |  |Configu- |   text-sm 500   |
|          |educativa|  |         |  | pagos   |  |descuent.|  | ración  |   máx. 2 líneas |
|          +---------+  +---------+  +---------+  +---------+  +---------+                 |
|           IconTile     IconTile     IconTile     IconTile     IconTile                   |
+------------------------------------------------------------------------------------------+
```

- Componentes: `ModuleBar` (admin-web) arriba; `PageHeader` (existente) para el título; `AppLauncher` (admin-web) compone
  `IconTile` (nuevo, `packages/ui`) dentro de un `nav` con nombre "Módulos".
- Rejilla: `repeat(auto-fill, minmax(6.5rem, 1fr))`, separación 24 px (12 px bajo `sm`). Las filas se alinean a la izquierda dentro
  del contenedor centrado.
- Sin cifras ni indicadores: un tablero con datos requeriría contratos que no existen y queda fuera de este corte.

### 4.2 Página de módulo (≥ 1024 px)

```
+------------------------------------------------------------------------------------------+
| BARRA DE MÓDULO  h-12  bg module-bar-bg  borde inferior module-bar-border                |
| [⊞ Inicio] | Caja y pagos | Cobrar  Caja ▾  [Pagos ▾]            [Cerrar sesión]        |
|            | (texto 16/600)|        ^^^^^^   ======== indicador 3 px + semibold          |
|            |               |                (contiene la pantalla actual)               |
|                                     +-------------------------+  panel pegado a la barra |
|                                     | | Pagos      (actual)    |  bg-bg-surface           |
|                                     |   Reversos de pago      |  shadow-md, radius-md    |
|                                     +-------------------------+  ítems de 36 px          |
+------------------------------------------------------------------------------------------+
| [Alerta de cierre de sesión fallido, solo si ocurre]                                     |
+------------------------------------------------------------------------------------------+
| MAIN #contenido  px-6 py-6 xl:px-8                                                       |
|   Migas: Pagos / Recibo 000123                                                           |
|   PAGE HEADER                                                                            |
|   CONTENIDO (tabla, detalle, formulario)                                                 |
+------------------------------------------------------------------------------------------+
```

- `<header>` contiene un único `<nav aria-label="Navegación principal">` con: el enlace Inicio, el nombre del módulo como texto (no
  enlace) y la lista de elementos. El grupo de cuenta queda fuera del `nav`, dentro del `header`.
- El nombre del módulo no es enlace a propósito: evita un tercer destino con el mismo texto que un elemento y evita colisiones de
  nombre accesible por subcadena ("Caja y pagos" contiene "pagos").
- Medidas: elementos de barra a alto completo (48 px), relleno horizontal 12 px, `text-sm` 14/20 peso 500; actual en 600. Panel:
  ancho mínimo 224 px, ítems de 36 px con relleno 12 px; el actual lleva fondo `primary-soft-bg`, texto `primary-soft-fg`, peso 600 y
  barra izquierda de 3 px `primary`.
- Radio 0 en los elementos de barra (como la referencia); `radius-md` en el panel.

### 4.3 Pantalla angosta (< 1024 px)

```
+------------------------------------------+
| [⊞ Inicio] | Caja y pagos…   [☰ Menú]    |   h-12; el nombre se trunca con elipsis
+------------------------------------------+
| PANEL "Menú" (abierto, empuja el contenido, no se superpone)                       |
|   Cobrar                                 |   enlaces de 44 px
|   CAJA                    (encabezado)   |   cada desplegable es una sección
|     Mi caja                              |   con encabezado en versalitas
|     Sesiones de caja                     |
|   PAGOS                                  |
|     Pagos  (actual)                      |
|     Reversos de pago                     |
|   ------------------------------------   |
|   [Cerrar sesión]   (solo < 640 px)      |
+------------------------------------------+
| MAIN                                     |
```

- Entre 640 y 1023 px, "Cerrar sesión" sigue en la barra; bajo 640 px pasa al final del panel.
- El panel es una divulgación en línea (botón con `aria-expanded` y `aria-controls`): no es modal, no atrapa el foco y empuja el
  contenido. Esc lo cierra y devuelve el foco a "Menú". Navegar lo cierra.
- En el lanzador, la barra angosta no tiene "Menú": solo Inicio, el nombre del producto y la cuenta.
- Con 1024 px o más y pantalla táctil (tableta horizontal) se usa la barra completa; el toque abre los desplegables (sección 5.4).

## 5. Interacción y accesibilidad de los desplegables

### 5.1 Patrón: navegación por divulgación, no menú

Se usa el patrón **Disclosure Navigation Menu** de WAI-ARIA APG: disparadores `<button aria-expanded aria-controls>` y paneles con
listas de enlaces. No se usan `role="menu"` ni `role="menuitem"`, porque:

1. Los destinos son páginas, no órdenes. El rol de menú impone el modelo de aplicación (foco itinerante, búsqueda por letra) y cambia
   el modo del lector de pantalla; la APG lo desaconseja para navegación de sitio.
2. Los enlaces siguen siendo enlaces: aparecen en la lista de enlaces del lector de pantalla, se abren en otra pestaña con el clic
   central y `getByRole("link")` los encuentra en las pruebas.
3. El primitivo `NavigationMenu` de Radix implementa este patrón (ya se depende de `radix-ui`). Sus valores por omisión de demora y su
   manejo del clic tras un hover deben verificarse al implementar: no se consultó su documentación para esta nota.

Los disparadores nunca navegan. Así el toque en pantallas táctiles tiene un solo significado (abrir) y no hay que distinguir entre
"tocar para abrir" y "tocar para ir".

### 5.2 Puntero (hover con intención)

| Regla | Valor |
|---|---|
| Apertura | El panel se abre tras **150 ms** de puntero quieto sobre el disparador. Un barrido rápido por la barra no abre nada. |
| Cambio entre disparadores | Con un panel ya abierto, pasar a otro disparador abre el suyo **sin demora** y cierra el anterior, durante 300 ms tras salir del primero. |
| Cierre | **300 ms** después de que el puntero sale del disparador y del panel. Volver antes cancela el cierre. |
| Zona muerta | El panel queda pegado al borde inferior de la barra, sin separación, para que el puntero pase sin cruzar un hueco. |
| Clic sobre un disparador abierto por hover | Lo **fija** abierto (no lo cierra). Un segundo clic lo cierra. Evita que el clic que sigue al hover cierre lo que la persona quería abrir. |
| Clic fuera | Cierra. |
| Movimiento | Aparición con opacidad y desplazamiento de 4 px en `--duration-fast` (100 ms) con `--ease-decelerate`. Con `prefers-reduced-motion: reduce`, sin animación. |

Cumple WCAG 1.4.13 (Contenido al pasar el puntero o al recibir el foco): **descartable** con Esc sin mover el puntero, **sobrevolable**
porque el panel es contiguo y el cierre espera 300 ms, y **persistente** hasta que se retiran el puntero y el foco o se descarta.

### 5.3 Teclado

| Tecla | Dónde | Efecto |
|---|---|---|
| Tab / Mayús+Tab | Barra | Recorre en orden: Inicio, elementos de barra (enlaces y disparadores), grupo de cuenta. El foco en un disparador **no** abre su panel. |
| Enter o Espacio | Disparador | Abre o cierra el panel. El foco queda en el disparador. |
| Flecha abajo | Disparador | Abre el panel y lleva el foco a su primer enlace. |
| Flecha arriba / Flecha abajo | Panel | Mueve el foco entre enlaces, sin dar la vuelta. Inicio y Fin van al primero y al último. |
| Tab | Último enlace del panel | Cierra el panel y pasa al siguiente elemento de barra. El panel sigue en el DOM inmediatamente después de su disparador. |
| Esc | Panel o disparador | Cierra el panel y devuelve el foco al disparador. |
| Enter | Enlace | Navega y cierra el panel. El foco tras la navegación sigue la regla actual del armazón (sin cambios en este corte). |
| Flecha izquierda / derecha | Barra | Mejora opcional: mueve entre elementos de barra. Tab sigue siendo el camino garantizado. |

No se agregan atajos globales: chocarían con los de los lectores de pantalla.

### 5.4 Toque

- Tocar un disparador abre su panel; tocarlo de nuevo, tocar fuera o tocar un enlace lo cierra.
- Los eventos de puntero de tipo `touch` no disparan la apertura por hover (no hay "hover fantasma" tras el toque).
- Objetivos: elementos de barra de 48 px de alto, ítems de panel de 36 px (44 px en el panel angosto), teselas de al menos
  104 × 112 px. Todos superan los 24 × 24 px de WCAG 2.5.8.

### 5.5 Indicación de lo actual

- El enlace de la pantalla actual lleva `aria-current="page"`, esté en la barra o dentro de un panel.
- El disparador cuyo panel contiene la pantalla actual lleva `aria-current="true"`, fondo `module-bar-active-bg`, peso 600 **y** la
  barra indicadora inferior de 3 px. Nunca solo color.
- En el lanzador, "Inicio" lleva `aria-current="page"`.

### 5.6 Foco visible

- Dentro de la barra: contorno de 2 px `--color-module-bar-focus`, desplazado −2 px (hacia adentro) para no recortarse en el borde.
  El foco global (`border-focus`) no sirve sobre la barra: daría 1.47:1.
- En el panel, el lanzador y el contenido: el foco global existente (2 px `border-focus`, desplazamiento 2 px).

### 5.7 Landmarks, nombres y enlace de salto

| Elemento | Marcado | Nombre accesible |
|---|---|---|
| Enlace de salto | Primer elemento enfocable, a `#contenido` | `shell.skipToContent` (existente) |
| Barra | `<header>` (banner) | — |
| Navegación de la barra | `<nav>` | "Navegación principal" (`shell.navigationLabel`, sin cambios) |
| Regreso al lanzador | `<a href="/">` con icono `LayoutGrid` y texto visible | "Inicio" (`navigation.home`, sin cambios) |
| Grupo de cuenta | `role="group"` | "Su cuenta" (`shell.accountLabel`, existente) |
| Contenido | `<main id="contenido" tabIndex={-1}>` | — |
| Teselas del lanzador | `<nav>` dentro de `main` | "Módulos" (`shell.modulesLabel`, nueva) |

Las pruebas de extremo a extremo dependen de una navegación llamada "Navegación principal" con un enlace "Inicio": ambos se
conservan, y el texto "Inicio" es visible (no solo `aria-label`), lo que respeta el principio de "nunca iconos mudos".

### 5.8 Orden de foco completo

Página de módulo: enlace de salto → Inicio → elementos de barra en orden (y, si un panel está abierto, sus enlaces tras su
disparador) → "Cerrar sesión" → contenido. En angosto: enlace de salto → Inicio → "Menú" → (enlaces del panel, si está abierto) →
"Cerrar sesión" (o al final del panel bajo 640 px) → contenido. Lanzador: enlace de salto → Inicio → "Cerrar sesión" → teselas en
orden de lectura.

## 6. Estados

El armazón no tiene lecturas propias además de la sesión; sus estados de carga y error son los existentes de `SignedInPage`.

| Pantalla | Carga | Vacío | Error | Éxito |
|---|---|---|---|---|
| Lanzador | Sin cambios: `SignedInPage status="loading"` mientras se lee la sesión. No hay esqueleto de teselas porque los permisos llegan con la sesión. | `EmptyState` con `home.empty.title` y `home.empty.description`. | Sin cambios: `SignedInPage status="error"` con su mensaje y "Reintentar". | Rejilla de teselas. |
| Barra de módulo | Igual que el lanzador. | Módulo sin entradas visibles: no se muestra; la barra queda con Inicio, el nombre del producto y la cuenta. | Cierre de sesión fallido: franja con `signedIn.signOutFailed` bajo la barra. | Elementos del módulo con lo actual marcado. |

## 7. Microcopy (claves de i18n, es-HN)

Nuevas (también en el catálogo `en`, sección 9):

| Clave | Valor es-HN |
|---|---|
| `navigation.modules.community` | Comunidad educativa |
| `navigation.modules.charges` | Cargos |
| `navigation.modules.cashPayments` | Caja y pagos |
| `navigation.modules.scholarships` | Becas y descuentos |
| `navigation.modules.settings` | Configuración |
| `navigation.menus.chargesQueries` | Consultas |
| `navigation.menus.chargesCorrections` | Correcciones |
| `navigation.menus.cashbox` | Caja |
| `navigation.menus.payments` | Pagos |
| `navigation.menus.scholarships` | Becas |
| `navigation.menus.discounts` | Descuentos |
| `shell.modulesLabel` | Módulos |
| `shell.moduleMenu` | Menú |
| `shell.closeModuleMenu` | Cerrar menú |
| `home.title` | Inicio |
| `home.description` | Elija un módulo para empezar. |
| `home.empty.title` | Aún no tiene módulos disponibles |
| `home.empty.description` | Su cuenta no tiene permiso para ningún módulo. Pida acceso a la persona que administra los usuarios de su institución. |

Se conservan sin cambio: `navigation.home`, todas las etiquetas de entrada `navigation.*`, `shell.brand`, `shell.navigationLabel`,
`shell.accountLabel`, `shell.skipToContent`, `signedIn.signOut`, `signedIn.retrySignOut`, `signedIn.signOutFailed`.

Se retiran: `navigation.groups.*`, `shell.collapseSidebar`, `shell.expandSidebar`, `shell.closeSidebar`, y las claves del marcador de
posición actual de Inicio en `app/router.tsx` si ninguna otra pantalla las usa.

## 8. Tokens visuales

### 8.1 Referencia (no se copia)

Valores del cliente web de Odoo 18 y 19 (SCSS de `odoo/odoo`, LGPL-3), solo como referencia de proporciones: barra de 46 px con el
color de marca de fondo, texto blanco al 90 %, hover y activo con negro al 8 %, radio 0 en la barra, radio base 4 px, fuente del
sistema a 14 px, fondo del cliente gris 100 y tarjetas blancas. Marca de la edición comunitaria `#71639E` (5.27:1 con blanco);
marca de la edición empresarial `#714B67` (7.23:1 con blanco). El nombre, el logotipo y los iconos de aplicación de Odoo son marcas:
**no aparecen en la interfaz**; los iconos son de `lucide-react`.

No se invocó la skill `ui-ux-pro-max`: la dirección visual la fija el pedido del propietario y los valores vienen de la fuente
primaria anterior.

### 8.2 Tres candidatos de primario

Contraste calculado con la fórmula de luminancia relativa de WCAG 2.x. El contraste es simétrico: "blanco sobre el color" y "el color
sobre blanco" dan la misma razón. Se agrega el contraste sobre el lienzo (`bg-canvas`, `#F8FAFC`), que es donde se lee el primario
como texto o borde.

| Candidato | Hex | Tono | Blanco sobre él = él sobre blanco | Sobre lienzo `#F8FAFC` | Lectura |
|---|---|---|---|---|---|
| A. Ciruela profunda | `#683F5F` | 313° (familia empresarial, más oscuro) | 8.52:1 | 8.14:1 | La más parecida a la referencia empresarial. Tono cálido, cercano al magenta: junto al rojo de "Vencido" se lee como familia roja. |
| **B. Malva institucional** | **`#66497E`** | **273° (entre ambas marcas)** | **7.45:1** | **7.12:1** | Reconocible como "estilo Odoo" sin copiar ninguna de sus dos marcas. Frío y sobrio; no se confunde con ningún estado financiero. |
| C. Índigo violeta | `#574D8F` | 249° (familia comunitaria, más oscuro) | 7.33:1 | 7.01:1 | La más fría. Se acerca al azul de "Pendiente" (`#0284C7`) y al zafiro actual: el cambio se percibe poco. |

Los tres cumplen AA para texto normal (4.5:1) y AAA (7:1) con blanco. La recomendación de diseño fue B (`#66497E`), por su distancia
de los colores de estado. **Decisión del propietario (2026-12-15): C, `#574D8F`** (índigo violeta, cercano al `#71639e` de la versión
Community de Odoo). Su tono queda más cerca del azul de "Pendiente" que B; la diferencia se cubre porque los estados nunca dependen
solo del color (texto y punto, `07` §2) y porque la serie 4 de gráficos se mueve (ver 8.4).

### 8.3 Escala del primario elegido (`primitives.css`)

Reemplaza los once pasos `--palette-primary-*` del zafiro. Solo cambia `primitives.css`; los nombres de token no cambian. Pasos
claros: mezcla de `#574D8F` con blanco; pasos oscuros: mezcla con negro. Contrastes calculados con la fórmula de WCAG 2.x.

| Paso | Hex | Uso principal | Contraste verificado |
|---|---|---|---|
| 50 | `#F5F4F8` | `primary-soft-bg` | `primary-700` sobre él: 8.30:1 |
| 100 | `#EBEAF2` | — | — |
| 200 | `#D3D1E2` | — | — |
| 300 | `#AEAAC9` | Enlace en oscuro; foco e indicador de la barra en oscuro | Sobre `#0B1220`: 8.37:1; sobre barra oscura `#1C1A27`: 7.66:1 |
| 400 | `#8D86B3` | Foco en oscuro; serie 1 de gráficos en oscuro | Sobre `#0B1220`: 5.52:1 |
| 500 | `#6F669F` | `border-focus` (anillo global) | Sobre blanco: 5.15:1; sobre lienzo: 4.92:1 |
| 600 | `#574D8F` | `primary`, fondo de la barra, caja de icono de las teselas | Blanco sobre él: 7.33:1 |
| 700 | `#494178` | `primary-hover`, `text-link`, `primary-soft-fg` | Sobre blanco: 9.09:1 |
| 800 | `#3B3461` | `primary-active` | Sobre blanco: 11.35:1 |
| 900 | `#2D284A` | — | — |
| 950 | `#1E1A31` | Reservado (antes fondo de la barra lateral) | — |

### 8.4 Tokens semánticos nuevos (`semantic.css` y `themes.css`)

Barra de módulo, solo panel administrativo. Valores sólidos (sin transparencia) para que las pruebas de contraste los calculen.

| Token | Claro | Oscuro | Uso | Contraste (claro / oscuro) |
|---|---|---|---|---|
| `--color-module-bar-bg` | `var(--palette-primary-600)` `#574D8F` | `#1C1A27` | Fondo de la barra | — |
| `--color-module-bar-fg` | `#EEEDF4` (blanco al 90 % compuesto) | `#E2DFEC` | Texto de elementos y nombre del módulo | 6.31 / 13.05 sobre el fondo |
| `--color-module-bar-hover-bg` | `#504784` (negro al 8 % compuesto) | `#2A2738` | Hover del elemento | `fg` sobre él: 7.01 / 11.07 |
| `--color-module-bar-active-bg` | `#504784` | `#2A2738` | Elemento actual (token propio aunque hoy iguale al hover) | `active-fg` sobre él: 8.15 / 14.53 |
| `--color-module-bar-active-fg` | `#FFFFFF` | `#FFFFFF` | Texto del elemento actual | ver fila anterior |
| `--color-module-bar-indicator` | `#FFFFFF` | `var(--palette-primary-300)` `#AEAAC9` | Barra inferior de 3 px del actual | ≥ 3:1: 7.33 y 8.15 / 7.66 y 6.50 |
| `--color-module-bar-focus` | `#FFFFFF` | `#AEAAC9` | Contorno de foco dentro de la barra | ≥ 3:1: 7.33 / 7.66 |
| `--color-module-bar-border` | `var(--palette-primary-700)` | `#2A2738` | Borde inferior (decorativo) | No aplica |
| `--color-launcher-icon-bg` | `var(--palette-primary-600)` | igual | Caja del icono de la tesela | Icono blanco: 7.33 |
| `--color-launcher-icon-fg` | `#FFFFFF` | igual | Icono de la tesela | ver fila anterior |

Alias oscuros existentes que cambian de valor: `--dark-text-link` → `#AEAAC9` (8.37:1 sobre `#0B1220`), `--dark-border-focus` →
`#8D86B3` (5.52:1), `--dark-primary-soft-bg` → `#26223A` con `--dark-primary-soft-fg` → `#AEAAC9` (6.84:1), `--dark-chart-1` →
`#8D86B3`.

**Gráficos:** `--color-chart-1` sigue al primario y se vuelve índigo violeta; `--color-chart-4` (`#6D28D9`, violeta; `#A78BFA` en oscuro)
quedaría indistinguible de él. Se propone que la serie 4 pase al zafiro saliente: `#1D4FB0` en claro y `#7096DE` en oscuro, cuyos
contrastes ya publica `07` §3.6.

**Se retiran** los nueve `--color-sidebar-*` (claro y oscuro) cuando la barra lateral deje de existir: sin consumidor serían tokens
muertos.

### 8.5 Medidas, tipografía, grises y radios

| Pieza | Valor | Razón |
|---|---|---|
| Alto de la barra | 48 px (`h-12`) | La referencia usa 46 px; 48 respeta la base de 4 px. Reemplaza los 56 px de la barra superior actual. |
| Elemento de barra | Alto completo, relleno horizontal 12 px, `text-sm` 14/20, peso 500 (600 el actual), radio 0 | Proporción de la referencia ajustada a la base de 4 px. |
| Nombre del módulo | `text-base` 16/24, peso 600, `module-bar-fg`, truncado con elipsis | Jerarquía sobre los elementos. |
| Panel desplegable | Ancho mínimo 224 px, ítems de 36 px, `radius-md` (6 px), `shadow-md`, borde `border-subtle`, fondo `bg-surface` | `07` §5.3 ya asigna `shadow-md` a los menús. |
| Tesela | Área mínima 104 × 112 px, relleno 12 px, `radius-lg` (8 px); borde transparente que pasa a `border-subtle` con fondo `bg-surface` y `shadow-md` en hover | Sin salto de maquetación al aparecer el borde. |
| Caja del icono | 64 × 64 px, `radius-xl` (10 px), `shadow-sm`; icono lucide de 32 px, trazo 1.75 | Equivalente a los iconos de aplicación de la referencia, en un solo color. |
| Etiqueta de tesela | `text-sm` 14/20, peso 500, `text-primary`, centrada, máximo 2 líneas | Legible sin competir con el icono. |
| Tipografía | **Se conserva Inter Variable** | La referencia usa la pila del sistema, pero `07` §4.3 depende de cifras tabulares y de los rasgos `zero`, `cv05` y `cv08` de Inter (`font-identifier`) para importes y correlativos; la pila del sistema no los garantiza en Windows. |
| Grises | **Se conservan los neutros pizarra** (`neutral-50` `#F8FAFC` ≈ gris 100 de la referencia `#F8F9FA`) | La diferencia es imperceptible y cambiarlos reabriría todas las tablas de contraste de `07` §3.6. |
| Radios | Se conserva la escala de `07` §5.2 | La referencia usa 4 px base; la diferencia de 2 px en botones no aporta parecido y rompería consistencia. |

Las teselas usan **un solo color** (el primario) y no un color por módulo: los colores categóricos de módulo competirían con los
colores de estado financiero, y la etiqueta, no el color, identifica cada módulo.

## 9. Criterios de aceptación de accesibilidad (AA)

1. axe-core sin violaciones críticas ni serias en: lanzador, lanzador vacío, página de módulo con un panel abierto y panel angosto
   abierto, en tema claro y oscuro (puerta de rutas renderizadas).
2. Cada par de color de la sección 8.4 pasa la prueba de contraste de tokens: texto ≥ 4.5:1, indicador y foco ≥ 3:1.
3. Todo destino de la barra y del lanzador es alcanzable y activable solo con teclado, con las teclas de la sección 5.3.
4. Esc cierra cualquier panel y devuelve el foco a su disparador, sin mover el puntero (WCAG 1.4.13).
5. El puntero puede pasar del disparador al panel sin que se cierre; el panel no se cierra antes de 300 ms tras salir.
6. La pantalla actual se anuncia con `aria-current="page"` y se distingue sin color (peso e indicador).
7. Los disparadores exponen `aria-expanded` correcto en ambos estados y no usan `role="menu"`.
8. Existe un solo `nav` llamado "Navegación principal" y contiene un enlace "Inicio" con texto visible.
9. El foco es visible en todo elemento: sobre la barra con `module-bar-focus`, fuera de ella con el foco global.
10. Con 200 % de zoom (1280 px de ventana) la barra pasa al modo angosto sin perder destinos ni superponer texto; con 320 px de ancho
    no hay desplazamiento horizontal (WCAG 1.4.10).
11. Con `prefers-reduced-motion: reduce` el panel aparece sin animación.

## 10. Impacto si se adopta

### 10.1 Componentes nuevos

Se respeta la convención de `07` §6.1: el armazón (hoy `SideNavigation`) vive en `apps/admin-web`; `packages/ui` recibe solo piezas
genéricas.

| Componente | Lugar | Nivel | Props principales |
|---|---|---|---|
| `NavigationMenu` | `packages/ui/src/molecules/navigation-menu` (sobre `radix-ui`) | Molécula | `label: string`; `items: ({ kind: "link"; id; label; href; current } \| { kind: "group"; id; label; current; links: { id; label; href; current }[] })[]`; `onNavigate(href)`; `openDelayMs?` (150); `closeDelayMs?` (300); `tone?: "brand" \| "surface"`. Historias portables y `test:a11y`. |
| `IconTile` | `packages/ui/src/molecules/icon-tile` | Molécula | `label: string`; `href: string`; `icon: ReactNode`; `onNavigate(href)`. |
| Variante `inverse` de `Button` | `packages/ui/src/atoms/button` | Átomo (variante) | Fondo transparente, texto `module-bar-fg`, hover `module-bar-hover-bg`, foco `module-bar-focus`. Para "Cerrar sesión" sobre la barra. Se documenta en `02`. |
| `ModuleBar` | `apps/admin-web/src/app/shell/components` | Organismo (presentación) | `homeLabel`; `homeHref`; `homeCurrent`; `contextLabel` (módulo o producto); `navigationLabel`; `items` (forma de `NavigationMenu`); `onNavigate`; `compactMenuLabels: { open; close }`; `account: ReactNode`. |
| `AppLauncher` | `apps/admin-web/src/app/home/components` | Organismo (presentación) | `title`; `description`; `navigationLabel`; `modules: { id; label; href; icon }[]`; `onNavigate`; `empty: { title; description }`. |
| `LauncherContainer` | `apps/admin-web/src/app/home` | Contenedor | Calcula los módulos visibles con `can` y el registro; reemplaza `HomeContainer` de `app/router.tsx`. |
| `navigation-modules.ts` y `module-navigation.ts` | `apps/admin-web/src/app` y `src/shared/navigation` | Datos y funciones puras | Registro de módulos; `visibleModules`, `currentModule`, `moduleBarItems`, `moduleLanding`. Con pruebas unitarias. |

Ningún identificador se llama `Topbar` ni `Sidebar`, como exige `structure.test.ts` (sucesor de AW60).

### 10.2 Código y pruebas que cambian

| Archivo | Cambio |
|---|---|
| `apps/admin-web/src/app/shell/components/SideNavigation.tsx` y `.test.tsx` | Se eliminan. |
| `apps/admin-web/src/app/shell/use-expanded-groups.ts`, `use-sidebar-collapsed.ts` y sus pruebas | Se eliminan; la clave `confia.admin.sidebar.collapsed` de `localStorage` queda sin uso. |
| `AppShell.tsx` y `AppShell.test.tsx` | Usan `ModuleBar`; la alerta de cierre fallido pasa a una franja bajo la barra. |
| `AppShellContainer.tsx`, `AppShellContainer.test.tsx`, `AppShellPermissions.test.tsx` | Construyen los elementos del módulo actual; pruebas nuevas: módulo oculto sin entradas, desplegable de una entrada dibujado como enlace, módulo actual por coincidencia más larga, `aria-current`. |
| `shared/navigation/navigation-entry.ts` | Se retiran `group`, `NavigationGroupId` y `NAVIGATION_GROUP_ORDER`. Cada `feature.tsx` pierde el campo `group`. |
| `app/router.tsx` | `HOME_ENTRY` y `HomeContainer` dan paso a `LauncherContainer`. |
| `app/structure.test.ts` | Sin cambio de regla; conviene renombrar la descripción del caso para nombrar `ModuleBar` y `AppLauncher` como el armazón vigente. |
| `e2e/support/navigation.ts` (`clickNavigationLink`) | Misma firma. Busca el enlace en "Navegación principal" con `exact: true`; si no está, abre uno por uno los disparadores con `aria-expanded="false"` (abrir uno cierra los demás); si sigue sin estar, pulsa "Inicio", activa la tesela del módulo según un mapa `entrada → módulo` del propio soporte de e2e, y repite. Los llamadores (`catalog.ts`, `students.ts`, `charges.ts`, …) no cambian. |
| `e2e/support/a11y-matrix.ts` y `a11y-paths.ts` | Estados nuevos: lanzador, lanzador vacío, panel abierto, panel angosto abierto, en ambos temas. |
| Pruebas de tokens de `packages/ui` (contraste, paridad, cadena) | Pares nuevos de la barra y del lanzador; alias oscuros nuevos; retiro de `sidebar-*`; `chart-4` nuevo. |
| `packages/ui/src/index.ts` | Exporta `NavigationMenu` e `IconTile`. |
| Catálogos `es-HN` y `en` de `admin.json` | Claves de la sección 7. |

### 10.3 Documentación

| Documento | Cambio |
|---|---|
| `docs/ui-ux/07` | Reescritura de §3.1 (escala primaria), §3.4 (tokens de la barra de módulo en lugar de la barra lateral), §3.6 (tablas de contraste), §3.7 (serie 4), §5.1 (medidas del armazón) y §6.1 (armazón). |
| `docs/ui-ux/00` | Nota fechada al final: la fila "Navegación" del panel pasa de barra lateral persistente a lanzador más barra de módulo. |
| `docs/ui-ux/04` (fijado por SHA-256) | Solo nota fechada al final: §1.1 queda reemplazado por esta nota de corte; las reglas de dos niveles, de permisos y de "nunca solo color" se mantienen. |
| `docs/ui-ux/01` | Nota fechada: `--breakpoint-lg` pasa a ser el umbral de la barra completa, ya no de la barra lateral. |
| `docs/ui-ux/06` (fijado por SHA-256) | Nota fechada solo si algún flujo describe pasos por la barra lateral; revisar al implementar. |
| `docs/ui-ux/02` | Entradas del catálogo para `NavigationMenu`, `IconTile` y la variante `inverse`. |
| `docs/09-roadmap-y-fases.md` | Línea de avance solo si el experimento se fusiona. |

## 11. Decisiones del propietario (2026-12-15)

1. **Color primario:** C, `#574D8F` (índigo violeta). Escala y tokens en 8.3 y 8.4.
2. **Mapa de módulos:** aprobados los cinco módulos de la sección 2 tal como están.
3. **Íconos del inicio centrados, más grandes y con color propio** (pedido del propietario tras probar en local): las filas de mosaicos se centran; la caja del ícono pasa de 64 a 80 px (tamaño `lg` de `IconTile`); cada módulo toma un acento que sustituye el color único de 4.1 y 8.5: Comunidad educativa zafiro `#1D4FB0`, Cargos ámbar `#B45309`, Caja y pagos verde azulado `#0F766E`, Becas y descuentos rosa `#BE185D`, Configuración pizarra `#475569`. Todos superan 4.5:1 bajo el ícono blanco (`tokens.contrast.test.ts`) y valen igual en ambos temas. La etiqueta sigue nombrando el módulo; el color solo ayuda a reconocerlo.

## 12. Lo que se construyó (2026-12-15)

Se construyó lo descrito en las secciones 2 a 10, con estas diferencias respecto al diseño:

- **Disclosure propio en lugar de Radix.** `NavigationMenu` de `packages/ui` es un patrón de navegación con botones de divulgación (`aria-expanded`) hecho a mano: `NavigationMenu` de Radix cierra con un retraso fijo de 150 ms y cierra el menú con el clic que sigue al puntero. Abre al pasar el puntero tras 150 ms, con clic, Enter, Espacio o flecha abajo, y Esc cierra.
- **Landmark anidado.** El landmark «Navegación principal» contiene el enlace «Inicio», el nombre del módulo y un `nav` anidado, nombrado con el módulo, que aloja los menús. Debajo de 1024 px los elementos se pliegan en un «Menú» dentro del mismo landmark.
- **Título del lanzador.** La página de inicio tiene el encabezado de nivel 1 «Inicio» (ya no «Sesión iniciada.»); los recorridos de extremo a extremo lo esperan así.
- **Páginas de detalle.** Una ruta bajo una entrada exacta (por ejemplo `/payments/<id>`) conserva el módulo de esa entrada.
- **Marca.** La barra muestra el texto «CONFIA» en lugar de la imagen del logotipo.
- **Pruebas de extremo a extremo.** `e2e/support/navigation.ts` entra al módulo desde el lanzador y abre el menú por clic, con nombres exactos; `launcher.e2e.ts` prueba que el menú se abre al pasar el puntero y se cierra con Esc, y que el lanzador solo ofrece los módulos del rol. La matriz de la puerta de axe suma dos estados (`/` «launcher» y `/charges/plans` «module-menu-open»); el mínimo fijado sigue en 22.
- **Documentación.** Notas fechadas 2026-12-15 en `docs/ui-ux/00`, `04` y `07`; los fijados de `04` en `docs-notes.test.ts` se extendieron con la tercera nota. `docs/ui-ux/06` no describe pasos por la barra lateral y no cambió.
