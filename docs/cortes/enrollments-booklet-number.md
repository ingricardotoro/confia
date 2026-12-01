# Corte: número de talonario en la matrícula (students)

## Objetivo

Cada estudiante matriculado recibe de la institución un talonario de pagos en papel. Cuando el estudiante
paga por cualquier vía (efectivo en la caja o transferencia), lleva el talonario a la administración, que
lo llena después de validar el pago. La institución quiere que el sistema registre el número de talonario
que tiene el estudiante en cada año lectivo.

El número es un dato **informativo**: no participa en ninguna regla de dinero, no genera asientos y no
sustituye al comprobante del sistema.

## Fuera de alcance

- Registrar en cada pago la hoja o el folio del talonario que se llenó.
- Unicidad del número entre estudiantes: la institución lo administra en papel.
- Cargar el número desde la importación de matrículas por CSV.
- Buscar o filtrar el listado de matrículas por número de talonario.

## Modelo y reglas

- El número vive en la **matrícula** (`students_enrollment`), no en el estudiante: cada año lectivo puede
  tener su propio talonario y el del año anterior queda en el historial. Decisión del propietario
  (2026-11-30).
- Es opcional. Se puede indicar al matricular y cambiar o quitar después.
- Se normaliza quitando los espacios de los extremos. Vacío equivale a no tener número.
- Formato: de 1 a 30 caracteres; empieza con una letra o un dígito y solo admite letras sin tilde, dígitos,
  espacio, guion (`-`) y barra (`/`). Por ejemplo `0457`, `T-2026/0457`. El formato restringido evita texto
  libre y permite registrar el valor en la bitácora de auditoría.
- Se puede cambiar en cualquier estado de la matrícula y aunque el año lectivo esté cerrado, porque no
  afecta ninguna regla.
- La base de datos repite la regla de formato con una restricción `CHECK`.

## API

- `POST /api/v1/enrollments` acepta `bookletNumber` opcional.
- `PUT /api/v1/enrollments/{id}/booklet-number` con `{ "bookletNumber": "T-2026/0457" }` o
  `{ "bookletNumber": null }` para quitarlo. Devuelve la matrícula. Permiso `students:update`.
- Las respuestas de matrícula incluyen `bookletNumber` (nulo si no tiene).
- Auditoría: la matrícula creada registra el número en su estado; el cambio escribe
  `students.enrollment.booklet-number-changed` con el valor anterior y el nuevo.

## Pantalla (admin-web)

- Formulario de matrícula: campo opcional «Número de talonario».
- Detalle de la matrícula: muestra el número («Sin talonario» si no tiene) y una acción para cambiarlo, con
  un diálogo que permite guardarlo o quitarlo.

## Casos límite a probar

- Sin número, número vacío y número solo con espacios: queda sin número.
- 30 caracteres aceptado; 31 rechazado.
- Caracteres fuera del formato (tilde, `#`, salto de línea) rechazados con error de campo.
- Cambiar el número de una matrícula retirada o de un año cerrado: permitido.
- Usuario sin `students:update`: 403 y el intento queda auditado.
- Otra institución no puede leer ni cambiar el número (RLS).

## Criterio de aceptación

Un usuario administrativo matricula a un estudiante con el talonario `T-2026/0457`, lo ve en el detalle, lo
cambia a `T-2026/0458` y la bitácora registra el valor anterior y el nuevo.
