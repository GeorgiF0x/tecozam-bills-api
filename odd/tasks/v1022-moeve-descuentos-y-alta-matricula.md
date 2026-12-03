# v1.0.22: descuentos Moeve/Cepsa en import y cotejo + alta de matrícula nueva

Objetivo: cerrar la incidencia nº 7 del 19/11 (descuento Cepsa) y el 500 al dar de alta una matrícula desde la PWA.
Rama: `fix/v1.0.22-moeve-descuentos` (api); web/pwa solo si hace falta. Entrega: commits por unidad, push a main con confirmación.
Tests: JUnit/Mockito (`./mvnw test`), IT contra `tecozam-mssql-dev`, E2E real en local (backend 8090/8091 + facturas reales de `CEPSA 2026/`).

## Specs

- **S1. Avisos falsos en facturas Moeve.**
  - Cliente: «he hecho pruebas en más y muchas siguen apareciendo, en otras no pero esas son pocas».
  - Las líneas «Promoción 5 cts./litro» son un descuento y no deben generar «importe negativo en un concepto que no es descuento».
  - Dato: 270 de 283 avisos en BA72400000032674 y 868 de 882 en BA72400000117076.
- **S2. Cotejo de tickets Moeve contra el importe antes del descuento.**
  - Cliente: «Este ticket debería estar el movimiento en la factura 32674 de Cepsa pero no lo encuentra en el cotejo. Y como este muchos, antes más pero sigue pasando».
  - Caso: ticket 04/03/2026 19:20:10, 59,48 €, tarjeta ****4814 frente a la operación 04-03-2026 19:19:43 (36,36 L × 1,636 = 59,48; descuento LIS −3,527; final 55,95).
  - El cotejo debe aceptar el importe antes del descuento, también en facturas ya importadas, sin reimportar.
- **S3. Reevaluación de incidencias.** Los tickets ya en INCIDENCIA/PRECIO_NO_CONCUERDA automática, con la operación vinculada y sin resolver, pasan a COTEJADO si con el importe antes del descuento ya cuadran. Las incidencias tocadas por una persona no se tocan.
- **S4. «No les sale para darle a marcar como revisada».**
  - El cliente importa con el lector propio, no con IA: los avisos son informativos y la factura ya está en el cotejo.
  - Hay que corregir la guía del departamento. No se cambia código.
- **S5. Alta de matrícula nueva.**
  - Cliente: «No nos deja tampoco subir una matrícula nueva».
  - PWA, «Añadir vehículo nuevo», matrícula 6880NCL, alias «Coche», «Dar de alta y asignar» → «Algo ha fallado en el servidor. Intentalo de nuevo en unos segundos.»
- **S7. Modo IA (opción A).** Usuario: «si , prepara la a».
  - La lectura con IA de Moeve extrae también el descuento de cada operación, en negativo en `dtoTotal`, con el importe final en `importeTotal`. Así el cotejo con el importe antes del descuento funciona igual que con el lector propio.
  - En Repsol y en el resto de proveedores no cambia nada: se ignora el descuento.
- **S8. Sin errores de servidor.** Usuario: «antes de enviarles anda quiero asegurarme de que no haya mas errores de servidor».
  - Revisar contra un esquema como el del cliente: CHECK, UNIQUE, NOT NULL y longitudes.
  - Corregir los 500 que aparezcan. Confirmado: un ticket por OCR con un texto más largo que la columna (tickets.concepto 150) da 500, y la respuesta devuelve la sentencia SQL.
- **S6. Entrega.** Versión 1.0.22 en los tres números, guía para Diego y guía para el departamento.

## Tasks

- [x] T1 (S1): Moeve «Promoción …» → DESCUENTO. Ruta: inline.
  - RED: `parseExtractoPromocionEsDescuento` (OTROS); GREEN: 57/57.
- [x] T2 (S2): cotejo con el importe antes del descuento. Ruta: inline.
  - `Operacion.importeAntesDeDescuento()` usa `importe` o, si no hay, `importeTotal − dtoTotal` (con dtoTotal < 0), así que vale también para facturas ya importadas.
  - Cambia diffImporte, detectarDiscrepancia y la JPQL findParaCotejo.
  - RED: `cotejarPendientes_moeveCuadraConElImporteAntesDelDescuento`.
  - IT `ticketSinTarjetaCotejaConElImporteAntesDelDescuento`: falla sin el cambio de JPQL («INCIDENCIA») y pasa con él.
- [x] T3 (S3): reevaluar las PRECIO_NO_CONCUERDA automáticas. Ruta: inline.
  - `TicketRepository.findIncidenciasPrecioNoConcuerda` (con JOIN FETCH).
  - RED: `cotejarPendientes_reevaluaPrecioNoConcuerdaAutomatica` y `…noReevaluaPrecioRevisadoPorUnaPersona`; IT `incidenciaDePrecioAutomaticaSeReevalua`.
- [x] T4 (S5): 500 en el alta de matrícula. Ruta: inline.
  - Causa raíz: `CK_vehiculos_tipo` (V3) solo admite TURISMO/FURGONETA/CAMION/MAQUINARIA y `crearMiVehiculo` guarda «Sin clasificar».
  - Fix: `V42__vehiculos_tipo_texto_libre.sql`.
  - RED/GREEN contra la BD `tecozam_flyway`, construida por Flyway, backend en 8091: 500 → 201 en el alta, 201 en el préstamo y 409 si se repite la matrícula.
  - Sin IT automático: los tests usan el esquema de Hibernate, sin las CHECK de Flyway.
- [x] T5 (S1-S3, S5): E2E real en local, BD de Flyway, modo lector propio.
  - 32674: avisos 283 → 13; 270 promociones → DESCUENTO; el ticket de 59,48 € con tarjeta …4814 queda COTEJADO con E.S. LOESSA I.
  - 117076: avisos 882 → 14.
  - Suite: 536/536.
- [x] T6 (S4, S6): versión 1.0.22 y guías. Ruta: inline.
  - Versión: api c640e09; web 72569dd y pwa 99bb7bb, en las ramas `release/v1.0.22`.
  - `GUIAS/GUIA-ACTUALIZACION-2026-12-03.pdf` (TBM-2026-024, 4 páginas) y `GUIAS/NOVEDADES-2026-12-03.pdf` (2 páginas), sin desbordes.
  - La guía del departamento corrige la anterior: en modo lector propio no hay nada que marcar como revisado.
- [x] Verificador independiente (puntos de alto riesgo 1 y 3): un bloqueante corregido, ver L4. Revisión RDD (risk+reliability) aprobada y acusada; push a main el 03/12 (api 1052af0, web 72569dd, pwa 99bb7bb).

- [x] T7 (S7): IA de Moeve con `dtoTotal` (esquema, prompt y mapeo). Ruta: inline.
  - RED: `construirResultado_moeve_guardaElDescuento` y `…descuentoPositivoSeNormaliza`. `…repsol_ignoraElDescuento` fija que Repsol no cambia.
  - Prueba real con OpenAI sobre la 32674 recortada a las páginas 81-83: esquema estricto aceptado y 45/45 operaciones con descuento; la del cliente da 55,95 con descuento −3,527 (59,477 antes del descuento).
  - Las «Promoción» salen como DESCUENTO, sin importe antes del descuento.
  - Suite: 545/545.
- [x] T8 (S8): recorte a la longitud de columna en los textos que vienen de fuera, y mensaje genérico en los 500 de OCR. Ruta: inline. Commit 55dc39e.
  - RED: `TextosLargosIT` (en la BD de desarrollo y en la de Flyway) y `TicketControllerOcrErrorTest`.
  - Real en 8091: ticket por OCR con estación de 169 y producto de 168 caracteres → 200, guardado con 150.
  - Suite: 549/549 en desarrollo y en Flyway.
- [x] T9 (S8): las peticiones mal formadas (JSON, fecha, enumerado, tipo de parámetro, parámetro que falta, ruta que no existe, método no permitido) devolvían 500; ahora dan 400, 404 o 405 con mensaje. Ruta: inline.
  - RED: `ErroresDePeticionIT`, 3/3 a 500.
  - Sondeo real en 8091: los 8 casos con su 4xx y mensaje, y un ticket válido sigue dando 201.

## Log

- **L1 (2026-12-03), petición original del cliente, reenviada por el usuario:** «ya estan en la 21 pero siguen tiendo errores y no les sale para darle a marcar comor evisada  Buenos dias, he estado haciendo pruebas con las facturas, la que te mandé con errores negativos está corregida, pero he hecho pruebas en más y muchas siguen apareciendo, en otras no pero esas son pocas  h:\TECOZAM\Tickets\image.png  Este ticket debería estar el movimiento en la factura  32674 de Cepsa pero no lo encuentra en el cotejo  Y como este muchos , antes más pero sigue pasando»
- **L2 (2026-12-03):** el usuario aprueba la v1.0.22 y añade: «vale a la lista de tareas tambien hay que añadir & 'h:\TECOZAM\Tickets\image copy.png'  No nos deja tampoco subir una matrícula nueva».
- **L3, diagnóstico con las facturas reales:**
  - Toda línea negativa es «Promoción 5 cts./litro», clasificada como OTROS (a veces con los km pegados al concepto).
  - El lector de Moeve calcula importeConIVA (el bruto) pero no lo guarda; la identidad es importeConIVA + dtoTotal(negativo) = importeTotal.
  - En 32674, 722 de 1030 repostajes tienen una diferencia bruto/neto superior al 5 %; en 117076, 765 de 891.
  - En la captura del cliente no aparece «Fuera del cotejo», así que trabaja en modo lector propio.
- **L4 (2026-12-03), verificador independiente sobre be66a4d..991f164:** S1 y S5 pasan; S2 y S3, parciales.
  - Bloqueante:
    - En las promociones, `dto_total` es DECIMAL(10,2) y vale lo mismo que el total, así que el importe antes del descuento daba 0.
    - Con 0, `difiereMasDe5` daba false y un ticket podía quedar COTEJADO contra una línea de −1,44 €.
  - Riesgos:
    - El cambio tocaba Repsol (y la importación Excel de Repsol, donde `importe` va sin IVA), algo no pedido.
    - «Marcar incidencia» sin observación conservaba la observación automática, así que T3 la habría reevaluado.
  - Corrección, en una sola tanda:
    - `importeAntesDeDescuento()` solo con dtoTotal < 0 e importeTotal > 0, ya sin usar `importe`: Repsol, IA y Excel quedan exactamente como antes. El mismo cambio en la JPQL.
    - `marcarIncidencia` sin observación antepone «Revisada a mano.» a la observación automática.
  - Tests nuevos:
    - `cotejarPendientes_promocionMoeveNoCuadraConUnRepostaje` (RED → GREEN)
    - `…noReevaluaIncidenciaVinculadaAUnaPromocion`
    - `…noReevaluaPrecioResuelto`
    - `marcarIncidenciaSinObservacion_dejaDeSerAutomatica` (RED → GREEN)
    - en el parser, el validador no da aviso de importe negativo
    - `VehiculoAltaCheckTipoIT`: la CHECK de V3 → error; V42 → alta correcta.
  - Recheck E2E en la BD de Flyway: el ticket de 59,48 € y el de 53,27 € quedan COTEJADOS con su repostaje; el de 52,90 €, con solo la promoción libre, queda en INCIDENCIA/PRECIO_NO_CONCUERDA.
  - Suite: 542/542.
- **L5 (2026-12-03), entorno de pruebas** (bills/fleet.z-innova.com, backend 1.0.22 desplegado):
  - Suite e2e: 29 pasan, 1 omitida y 2 fallos anteriores al cambio. `prestamo-alerta`: el test llama a `selectByTriggerId` sin índice. `operario-prestamos-readonly`: `operario/user123` ya no entra en el entorno de pruebas.
  - Playwright por la interfaz:
    - App, alta de 1022TST: POST /vehiculos/mios 201 y /prestamos/mis-prestamos 201.
    - Web en modo lector propio: la factura 32674 se importa con «13 aviso(s)» y sin «Fuera del cotejo».
    - Nuevo ticket manual sin tarjeta (04/03 19:20, 59,48 €) + Re-cotejar: COTEJADO con la operación 65726 (E.S. LOESSA I, 55,95 €).
    - Repsol A260737025: 687 operaciones y sin avisos.
  - Limpieza: modo IA restaurado; préstamo cancelado y vehículo y operario temporal borrados. Las facturas y el ticket se quedan en el entorno de pruebas.
  - Pendiente (S2 en modo IA): `LlmFacturaParser` no extrae el descuento por operación, así que en modo IA el cotejo de Moeve no tiene el importe antes del descuento.
- **L6 (2026-12-03):** «si , prepara la a» (respuesta a: que la IA extraiga también el descuento por operación).
- **L7 (2026-12-03), S7 en el entorno de pruebas en modo IA, por la interfaz:**
  - Factura Moeve sintética `tickets-sinteticos-prueba/factura-moeve-prueba-ia/` (BA72400000990001: 2 tarjetas, 6 líneas, total 253,04).
  - Importada con IA: 0 avisos y no queda «Fuera del cotejo».
  - Tickets manuales sin tarjeta + Re-cotejar:
    - 59,48 € → COTEJADO con la operación 66674 (DIESEL 55,95);
    - 77,58 € → COTEJADO con la 66677 (DIESEL 72,92), no con el AdBlue de 7,49 € de dos minutos después.
  - La promoción queda como DESCUENTO.
- **L8 (2026-12-03), auditoría de errores de servidor contra el esquema de Flyway:**
  - Las 14 CHECK coinciden con lo que escribe el código.
  - Los índices únicos tienen todos su comprobación previa (sin `@SQLRestriction`), así que dan 409.
  - Suite contra `tecozam_flyway`: 546/546. Los 12 errores eran un choque de datos de prueba y pasan al limpiar.
  - Diferencias de longitud entre Flyway y Hibernate en tickets, operaciones, tarjeta_resumenes, facturas y conceptos.
  - Prueba real: POST /tickets/ocr-validado con un producto de 168 caracteres → 500 «String or binary data would be truncated … column 'concepto'», y el cuerpo incluye el SQL.
