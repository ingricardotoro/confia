# Validación fiscal con el contador de la institución

**Para:** el contador de la institución.
**De:** el equipo de CONFIA.
**Fecha:** 2026-12-25.
**Estado:** pendiente de respuesta.

## Por qué se pide

CONFIA emite facturas y notas de crédito bajo el régimen de facturación del SAR (CAI). Varias
reglas fiscales se construyeron con valores provisionales, porque solo el contador de la institución
puede confirmarlos (riesgo R02, `docs/09-roadmap-y-fases.md`, fase F5). **No se emite ningún
documento fiscal real hasta que el contador confirme por escrito las respuestas de este cuestionario
y firme el acta de la sección final.**

## Cómo responder

- Cada pregunta describe primero cómo funciona hoy el sistema y después pregunta lo que hay que
  confirmar.
- Basta con «Correcto» cuando el valor actual sirve. Si no sirve, escriba el valor correcto y, si
  puede, la norma o resolución del SAR que lo respalda.
- Si una pregunta no aplica a la institución, escriba «No aplica».
- Las preguntas marcadas con **(bloqueante)** impiden emitir el primer documento real mientras no
  tengan respuesta.

---

## 1. Rangos CAI y alertas

**1.1 Formato del CAI.** Hoy el sistema acepta un CAI de 1 a 50 caracteres, con letras, dígitos y
guion. ¿Cuál es la longitud exacta y qué caracteres tiene un CAI del SAR?

Respuesta:

**1.2 Códigos de establecimiento y de punto de emisión.** Hoy se aceptan de 1 a 10 letras o dígitos.
¿Son siempre tres dígitos numéricos cada uno? **(bloqueante)**

Respuesta:

**1.3 Rangos que no se solapan.** Dos rangos del mismo establecimiento, punto de emisión y tipo de
documento no pueden compartir números, ni siquiera cuando uno de ellos está suspendido. ¿Puede un
CAI nuevo reutilizar números de un rango suspendido?

Respuesta:

**1.4 Alertas de consumo y de vencimiento.** El sistema avisa al llegar al 70 %, al 85 % y al 95 %
de los números consumidos, y a los 60, 30 y 15 días de la fecha límite de emisión. ¿Son adecuados
esos umbrales? ¿Debe bloquearse la emisión antes de agotar el rango y, si es así, a partir de qué
porcentaje?

Respuesta:

**1.5 Tipos de documento.** El sistema prevé factura, nota de crédito, nota de débito y recibo.
¿La institución necesita notas de débito? ¿Necesita recibos que no sean factura?

Respuesta:

## 2. Emisión de la factura y formato impreso

**2.1 Formato del número.** El número se forma así: establecimiento (3) - punto de emisión (3) -
tipo de documento (2) - correlativo (8), por ejemplo `001-001-01-00000001`. ¿Son correctas esas
longitudes y el guion como separador? **(bloqueante)**

Respuesta:

**2.2 Códigos de tipo de documento.** La factura usa el código `01` y la nota de crédito el `03`.
¿Son los códigos del SAR? ¿Cuáles corresponden a la nota de débito y al recibo?
**(bloqueante)**

Respuesta:

**2.3 A quién se factura.** La factura se emite a nombre del encargado que hizo el pago. Si el pago
no tiene encargado, se emite al responsable de facturación del estudiante, y si tampoco existe, no se
emite. ¿Es correcto facturar al encargado y no al estudiante? ¿Es válido un receptor sin RTN como
consumidor final? ¿A partir de qué monto es obligatorio el RTN? **(bloqueante)**

Respuesta:

**2.4 Formato del RTN.** Hoy se acepta un RTN de 1 a 20 dígitos. ¿Cuántos dígitos tiene un RTN
y cómo se escribe?

Respuesta:

**2.5 Líneas de la factura.** Cada cargo pagado es una línea con cantidad 1. En un pago parcial, el
impuesto y el descuento de la línea se reparten en proporción a lo pagado y se redondean una sola vez
a dos decimales (la mitad sube). El saldo a favor que deja un pago mayor a lo adeudado no se factura.
¿Es aceptable ese reparto? ¿Debe facturarse un anticipo?

Respuesta:

**2.6 Leyendas obligatorias.** El documento reserva el lugar de las leyendas legales, pero hoy no
imprime ningún texto, para no inventarlo. Indique el texto exacto de cada leyenda que debe imprimirse,
incluida la del CAI y la de la fecha límite de emisión. **(bloqueante)**

Respuesta:

**2.7 Conservación.** ¿Cuántos años deben conservarse los documentos fiscales emitidos?

Respuesta:

## 3. Impuesto sobre ventas (ISV) de los servicios educativos

**3.1 Tasa general.** ¿Cuál es la tasa general vigente del ISV y qué resolución la fija?
**(bloqueante)**

Respuesta:

**3.2 Tratamiento por concepto.** Para cada concepto indique si está gravado, exento o exonerado:
**(bloqueante)**

| Concepto | Gravado, exento o exonerado | Norma |
|---|---|---|
| Matrícula | | |
| Colegiatura (mensualidad) | | |
| Uniformes | | |
| Transporte | | |
| Libros y materiales | | |
| Otros cobros (excursiones, actividades) | | |

**3.3 Exento y exonerado en el documento.** Hoy una línea exenta se guarda sin tasa y sin motivo de
exención. ¿Debe la factura imprimir el motivo de la exención o el número de la resolución de
exoneración?

Respuesta:

**3.4 Cuándo se causa el impuesto.** El impuesto se registra en la contabilidad cuando se devenga el
cargo (al generar la mensualidad), y emitir la factura no lo vuelve a registrar. ¿El ISV se causa al
devengar el cargo, al facturar o al cobrar?

Respuesta:

## 4. Notas de crédito

**4.1 Acreditar por línea.** Una nota de crédito corrige la factura línea por línea, total o
parcialmente. El impuesto y el descuento se reparten en proporción y la diferencia de redondeo va a
la última línea. ¿Es aceptable acreditar así, incluidos importes parciales?

Respuesta:

**4.2 Motivos.** Los motivos disponibles son: error en el monto, error en el concepto, beca o
descuento posterior, devolución del pago y otro. Solo «otro» exige una explicación escrita. ¿La lista
está completa? ¿Todos los motivos deberían exigir explicación?

Respuesta:

**4.3 Efecto en el ISV.** Una nota de crédito reduce el ISV por pagar en el período en que se emite.
¿Es correcto?

Respuesta:

**4.4 Rango propio.** Las notas de crédito se numeran con su propio rango CAI, separado del de las
facturas, y quien emitió la factura no puede acreditarla. ¿El SAR exige un rango separado para las
notas de crédito?

Respuesta:

## 5. Anulación de facturas

**5.1 Plazo.** Solo se anula una factura que no tiene notas de crédito, el mismo día calendario
(hora de Honduras) en que se emitió. Fuera de ese plazo se corrige con una nota de crédito. ¿Cuál
es el plazo legal para anular? **(bloqueante)**

Respuesta:

**5.2 Factura ya pagada.** En CONFIA toda factura nace de un pago confirmado, así que toda factura
que se anula ya está pagada. ¿Puede anularse una factura ya pagada y entregada al encargado, o
siempre debe corregirse con una nota de crédito? **(bloqueante)**

Respuesta:

**5.3 Dos personas y 72 horas.** La anulación la solicita una persona y la aprueba otra, distinta
también de quien emitió la factura. La solicitud vence a las 72 horas. ¿Es aceptable ese
procedimiento?

Respuesta:

**5.4 Motivos.** Los motivos disponibles son: datos del receptor incorrectos, pago registrado por
error, factura emitida por error y otro, siempre con una explicación de 20 a 500 caracteres. ¿La
lista está completa?

Respuesta:

**5.5 Errores que no cambian montos.** ¿Cómo se corrige un error que no cambia el monto ni el
impuesto (por ejemplo, una dirección mal escrita fuera del plazo de anulación)?

Respuesta:

## 6. Continuidad de correlativos

**6.1 Números no utilizados.** Cuando un rango se suspende, vence o se cierra antes de agotarse, los
números que quedaron sin usar se muestran aparte como «no utilizados» y no se consideran huecos.
¿El SAR exige informar o justificar esos números?

Respuesta:

**6.2 Huecos justificados.** El reporte considera justificado un número solo cuando corresponde a
una factura anulada con una decisión aprobada. Cualquier otro número consumido sin documento es un
hueco sin justificar. ¿Es correcta esa forma de contar?

Respuesta:

---

## Acta de validación por escrito

Criterio de salida de la fase F5: el contador valida por escrito una factura, una anulación y una
nota de crédito emitidas en el ambiente de preproducción con datos realistas
(`docs/04-cumplimiento-fiscal-sar.md`, sección 13).

| Documento revisado | Número | Fecha de emisión | Conforme (sí/no) | Observaciones |
|---|---|---|---|---|
| Factura | | | | |
| Anulación de factura | | | | |
| Nota de crédito | | | | |

- Respondí todas las preguntas de este cuestionario: sí / no
- Preguntas que quedan abiertas (número):

Nombre del contador:

Número de colegiación:

Firma:

Fecha:

Recibido por (propietario de CONFIA):

Firma:

Fecha:
