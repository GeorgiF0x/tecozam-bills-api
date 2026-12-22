# v1.0.26: foto no guardada visible y rendimiento de las listas

Objetivo: que un fallo al guardar la foto de un ticket no pase en silencio y que las listas de Facturas y Operaciones carguen rápido con el volumen real del cliente, sin tocar datos existentes.
Rama: `feat/v1026-fotos-rendimiento` (api y web). Entrega: ask-on-risk. Tests: JUnit/Spring (`./mvnw test`, BD `tecozam_bills_test` de Flyway) y Playwright (`regresion-web` con `ADMIN_BASE_URL=http://localhost:3000`).

## Specs

- **S1. Foto no guardada, visible.** Propuesta: «Mientras tanto, si quieres, preparo para la próxima versión que un fallo al guardar la foto deje de ser silencioso: que el ticket quede marcado y que la web lo avise.» Usuario: «mmm si».
  - Hoy `TicketService.guardarFotos` captura cualquier error con un `log.warn` y el ticket se crea sin foto, sin que nadie lo vea (caso real en producción, 21/12).
  - Aceptación: si guardar una foto falla, el ticket se crea igual (los datos ya están en las líneas), sus observaciones dicen que la foto no se guardó y por qué, el log lo registra como error y el detalle de la web lo muestra.
- **S2. Rendimiento de las listas.** Usuario: «vale acabo de entrar detalles , hay que optimizar o algo tarda una barbaridad en cargar operaciones facturas etc , debe de haber un monton».
  - Medido en la demo (8.693 operaciones, 21/12): `/api/facturas` 1,85 s; la página de Operaciones pide `/api/operaciones?size=2000` y luego `?size=8693` (descarga todas al navegador).
  - Causas en el código: `FacturaService.toDTO` cuenta las operaciones cargándolas todas (`tr.getOperaciones().size()` por tarjeta y factura); consultas N+1 al mapear listas; la web de Operaciones descarga todas las filas para paginar en el navegador.
  - Aceptación: Facturas y Operaciones devuelven exactamente los mismos datos que antes, con menos consultas y menos tiempo, medido antes y después.
- **S3. No tocar datos existentes.** Usuario: «además pregunta para la optimizacion en las consultas etc , es IMPORTANTISIMO no tocar los datos existentes para que no se borren ni alteren».
  - Aceptación: ninguna migración de Flyway en esta versión; ningún `UPDATE`/`DELETE` nuevo sobre filas existentes; los cambios de S2 solo afectan a lecturas. S1 solo escribe en el ticket que se está creando.
- **S4. Gastos y Reportes lentos.** Usuario: «no , vamos a aprovechar para solucionar mas fallos». Elegido: «Gastos y Reportes lentos» (como Operaciones, descargan todas las operaciones al navegador).
  - Aceptación: mismas cifras que antes, sin descargar todas las operaciones al navegador.
- **S5. Orden de la lista de tickets.** Elegido: «Orden de la lista de tickets» («Que salgan primero los más recientes»).
- **S6. Tarjetas autocreadas sin aviso.** Elegido: «Tarjetas autocreadas sin aviso» («Al importar una factura se crean tarjetas nuevas sin verificar y nadie se entera»).
  - Aceptación: la oficina se entera de las tarjetas creadas al importar y puede confirmarlas. Respeta S3.
- **S8. Peajes subidos como combustible.** Usuario: «ppodemos poner algun tipo de comprobacion para los casos donde los operarios suban tikets de peaje como  combustible?». Propuesta aceptada con «vale»:
  - En la App, antes de enviar:
    - más palabras de peaje («ibilbidea», «recorrido», «túnel», Interbiak, Bidegi, nombres de autopista de las facturas);
    - aviso si está marcado «Combustible» sin litros (o con 0) y el producto no es carburante;
    - botón «Cambiar a Peaje» en el aviso.
  - En el servidor, si llega un ticket de combustible sin litros ni carburante: marca «Revisar» con el motivo «parece un peaje».
  - Aceptación: solo afecta a los tickets nuevos; S3.
- **S9. «Operación no existe» en peajes.** Propuesta aceptada con el mismo «vale»: «Para los peajes propongo: dejarlos pendientes mientras no haya ningún peaje importado de esas fechas; si aun así salta la incidencia, que el texto diga que puede faltar la factura de peajes del mes.»
  - Regla concreta: un ticket de peaje sin operación se queda PENDIENTE si su tarjeta no tiene ningún peaje importado posterior a la ventana de ±24 h. Si lo tiene, abre la incidencia con un texto que menciona la factura de peajes y el Vía-T.
  - Aceptación: las incidencias que ya existen no se tocan (S3). Se reintentan como hasta ahora y casan al importar su factura.
- **S10. Filtros individuales en Operaciones.** Usuario: «me parece que habria que separar los filtros porque veo que asi no pueden buscar bien combinadamente , osea dejaria el text con todo pero añadiria los individuales pero bueno eso despues de resolver el cotejamiento de peajes». Retomado con: «vale , el tema que dijimos antes de los filtros?».
  - Se mantiene la búsqueda general. Se añaden Proveedor, Tarjeta, Fecha desde, Fecha hasta e Importe, combinables y resueltos en el servidor con los parámetros que ya existen, más «Limpiar filtros».
- **S11. Buscador y filtros en Préstamos.** Usuario: «hay que agregar buscador y filtos a prestamos».
  - Buscador (trabajador, recurso, centro de coste) y filtros por Estado y Recurso, en el navegador.
- **S12. Peajes pagados con Vía-T.** Usuario: «pero todo esto como resuelve el problema que nos plantea el departamento , que esque les falla al cotejar VIAT T?». Propuesta aceptada con «vale , si»: «Si un ticket de peaje no aparece en su tarjeta, buscarlo entre los cargos de Vía-T por hora e importe: - Si hay uno solo que cuadra: se vincula, pero como propuesta («Pagado con Vía-T») para que el gestor lo confirme. No se da por cotejado solo. - Si hay varios o ninguno: se queda como ahora.»
  - Regla concreta: mismo importe (±0,01 €) y ±15 min, solo en números del maestro de Vía-T. Usa la incidencia `TARJETA_DISTINTA`, así que se reintenta y se suelta como ella.
  - Un repostaje de la propia tarjeta con otro importe no cuenta como «aparece en su tarjeta».
  - Aceptación: S3 (sin migraciones ni cambios en incidencias puestas o resueltas por una persona).
- **S13. Vínculos equivocados y falsas incidencias en repostajes.** Propuesta aceptada con «si»:
  1. «**No vincular productos distintos**: una gasolina nunca se quedaría con un lavado.» Salvo que cuadren el importe (0,10 €) o los litros: ahí lo mal leído es el producto.
  2. «**Si la hora no cuadra pero la tarjeta, los litros y el importe son idénticos**, buscar en ±24 h y proponerlo como «Fecha incorrecta» para que lo confirme el gestor.» Solo tickets de una línea y si queda una única operación.
  3. «**Repostajes sin factura del mes en «Pendiente»**, igual que los peajes.» Misma regla que S9: su tarjeta no tiene ningún cargo que no sea peaje posterior a ±24 h.
  - Aceptación: S3. A los 30 días sigue saltando «Sin cotejar hace más de un mes».
- **S14. Aviso al vincular a mano.** Propuesta aceptada con «vale»: «un **aviso al vincular a mano** cuando el importe, los litros o la fecha no cuadren. […] No bloquearía, porque a veces la diferencia es legítima, y no tocaría datos existentes.»
  - Aceptación: sale al vincular desde Tickets y desde Operaciones; cancelar no escribe nada; con los datos cuadrados no sale. Supuesto: la fecha avisa a más de 24 h, porque se vincula a mano justo cuando falla la hora.
- **S15. Lector de facturas de Moeve.** Propuesta: «¿arreglo el lector antes de entregar la v1.0.26 a Diego? […] Solo afectaría a las facturas que se importen a partir de entonces; las ya importadas no se tocan». Usuario: «si arreglalol».
  - Aceptación: las líneas con el concepto partido entran con su importe; el total suma los bloques «RESUMEN IVA» de todas las páginas; una operación sin importe sale con «—», no con «NaN €».
- **S7. Mensaje de sesión caducada.** Usuario: «lo de la sesion que se cierra  por ahora no me parece malo perse , como mucho podriamos dar un mensaje ams concreto».
  - Aceptación: solo el mensaje; no se cambia cuándo caduca la sesión.

## Tasks

| ID | Spec | Ruta | Estado | Commit / evidencia |
|---|---|---|---|---|
| T1 | S1, S3 | inline (api) | hecho | api `e2884ea`; `TicketServiceTest.createOcrValidado_fotoNoGuardada_loDiceEnObservaciones`; `TicketServiceTest` 89/89 |
| T2 | S2, S3 | inline (api): conteos de Facturas con una consulta agregada | hecho | api `f40b363`; `FacturaListadoIT`: 12 consultas antes, 4 o menos después, mismos conteos que el detalle |
| T3 | S2, S3 | inline (api): carga por lotes de Hibernate | hecho | api `e5175ae`; `TicketListadoIT`: 10 consultas antes, 5 o menos después |
| T4 | S2, S3 | inline (solo web; el backend ya paginaba y filtraba): Operaciones paginada en el servidor | hecho | web `2fd6cc0`; `v1026.spec.ts` (rojo contra la demo y luego verde en local); regresión web 68/68 |
| T5 | S2 | inline: medir antes y después y comparar las respuestas | hecho | demo, 21/12, tras subir a `main`: `/facturas` 1,85 s → 0,38–0,57 s; Operaciones antes 2.000 filas (643 KB) + 8.693 (2,8 MB, 0,7–1,4 s), ahora 30 filas (10 KB, 0,21–0,27 s); `/operaciones/resumen` 0,21 s (4 KB) |
| T6 | S4, S3 | delegado (escritor, en paralelo con T8-web y T9): `GET /api/operaciones/resumen` agregado; Gastos paginado en el servidor; Reportes cuenta los tickets por estado sin descargarlos | hecho | api `c04d432` (`OperacionResumenIT`, `DashboardStatsIT`: 4 de 5 en rojo y luego verdes); web `017cfd0` (`v1026-gastos-reportes.spec.ts`: 2 en rojo y luego verdes; `arreglos-auditoria.spec.ts:181` actualizado porque fijaba el mecanismo antiguo `getAll`) |
| T7 | S5 | inline (api): `TicketService.findAll` ordena por `fechaHora` desc e `id` desc | hecho | api `5fc1919`; `TicketListadoIT.listar_losMasRecientesPrimero`: rojo (salían por id ascendente) y luego verde |
| T8 | S6, S3 | inline (api + web): la respuesta del import trae `tarjetasNuevas` y la web avisa con enlace a `?nuevas=1` | hecho | web `8d93ece`; `v1026.spec.ts` S6: rojo en las líneas 113 y 126, luego verde, y el caso sin tarjetas nuevas sigue igual. api `13c457a`; `TarjetasNuevasFacturaIT` y `FacturaLoteImportServiceTest`: rojo (no compilaba sin el campo) y luego verde |
| T10 | S8 | inline (pwa): aviso peaje/combustible con más señales y botón «Cambiar a Peaje» | hecho | pwa `b9fe0fa` (rama `feat/v1026-fotos-rendimiento`); web `da784bc` (`auditoria-app.spec.ts` S8: 2 en rojo y luego verdes; el repostaje normal no avisa); regresión de la App 14 de 15 (`alta-vehiculo-app` necesita el backend real) |
| T11 | S8, S3 | inline (api): `TicketLineaPlausibilidadValidator` marca «Revisar» un combustible sin litros ni carburante | hecho | api `64a6480`; `TicketLineaPlausibilidadValidatorTest`: rojo y luego verde. Solo con importe > 0, para que `camposNulosNoLanzanExcepcion` siga como antes |
| T12 | S9, S3 | inline (api): el cotejo deja PENDIENTE el peaje sin peajes posteriores de su tarjeta; texto nuevo | hecho | api `faff9dc`; `CotejoCasosIT`: 2 en rojo y luego verdes; también pasan `TicketServiceTest` y `CotejoLineasLitrosIT` |
| T13 | S10 | inline (web): filtros individuales en Operaciones | hecho | web `b39635a`; `v1026-filtros.spec.ts`: rojo (no había filtros) y luego verde; regresión web 76/76 |
| T14 | S11 | inline (web): buscador y filtros en Préstamos | hecho | web `b39635a`; `v1026-filtros.spec.ts`: rojo (no había buscador) y luego verde |
| T15 | S12, S3 | inline (api): respaldo por Vía-T en el cotejo de peajes | hecho | api `98cf461`, `32ab488`; `CotejoCasosIT`: 4 en rojo y luego verdes |
| T16 | S13, S3 | inline (api): productos distintos, hora equivocada y repostajes sin factura | hecho | api `98cf461`, `32ab488`; `CotejoCasosIT`: 2 en rojo y luego verdes, más 2 de protección; `observacionHumanaSobreviveAlCotejo` importa ahora una factura posterior (regla 3). `CotejoLineasLitrosIT` y `TicketServiceCreateOcrValidadoIT`: quien pierde la operación prestada queda PENDIENTE si falta su factura. Batería: 628 unitarias y 197 de BD, 0 fallos, 3 omitidos |
| T17 | S14 | inline (web): `use-avisos-vinculo.ts` y las dos ventanas de vincular | hecho | web `39c2519`; `v1026-aviso-vincular.spec.ts`: 2 en rojo contra la demo, 5 de 5 en verde en local; regresión web 81 de 81 |
| T18 | S15 | inline (api y web): `MoeveFacturaParser`, formato de importes y `use-avisos-vinculo.ts` | hecho en local, sin subir a la demo | api `6de5bf3`, web `067822a`; 4 pruebas del lector y 1 web, en rojo y luego en verde; 633 unitarias, 199 de BD (3 omitidas) |
| T9 | S7 | inline (web): texto más concreto en el aviso de sesión caducada del login | hecho | web `8047b26`; `v1026.spec.ts` S7: rojo contra la demo (texto antiguo), verde en local 3 de 3 |

## Log

- **L1 (2026-12-21):** petición original. «mmm si , ademas pregunta para la optimizacion en las consultas etc , es IMPORTANTISIMO no tocar los datos existentes para que no se borren ni alteren». Antes, el 21/12: «vale acabo de entrar detalles , hay que optimizar o algo tarda una barbaridad en cargar operaciones facturas etc , debe de haber un monton».
- **L2 (2026-12-21):** Gastos y Reportes también descargan todas las operaciones (`apiClient.getAll`); quedan fuera de esta versión hasta medir el efecto de T2 a T4.
- **L3 (2026-12-21):** T1 a T4 hechos. Batería del backend: 807 tests, 0 fallos, 3 omitidos. S3 se cumple: no hay migraciones nuevas y T2 a T4 solo cambian lecturas. T1 solo escribe en las observaciones del ticket que se está creando; `guardarFotos` tiene un único llamante, y en él las observaciones nunca son nulas («OCR validado con PIN…»). La web ya enseña las observaciones en el detalle del ticket, así que S1 no necesita cambios en la web. Operaciones: antes pedía `size=2000` y luego `size=8693`; ahora pide 30 filas cada vez. Siguiente paso: revisión RDD de los commits y medir tiempos en la demo cuando el usuario autorice el push.
- **L4 (2026-12-21):** cambio de comportamiento de T4. El buscador de Operaciones ahora usa el `q` del servidor (`OperacionRepository.findWithFiltersEager`): busca en establecimiento, concepto original, tarjeta, conductor y referencia, sin distinguir mayúsculas. El de antes buscaba en el texto de todas las columnas (fecha, importe…) e ignoraba las tildes. Coincide con el texto de ayuda del buscador («establecimiento, tarjeta, conductor...»). Pendiente de contárselo al usuario.
- **L5 (2026-12-21):** revisión RDD. El usuario aceptó revisar los dos candidatos («Revisar este cambio»).
  - api (`4d3250a..54ca786`): resiliencia y fiabilidad. Aprobada y acusada (lineage `review-c801296cbada3005`). Un aviso no bloqueante, R3-001: el texto de la foto se concatena sin límite de longitud. Comprobado: la columna `tickets.observaciones` es `NVARCHAR(MAX)` desde V31 y el caso nulo no se da, así que no hay riesgo.
  - web (`bad4280..2fd6cc0`): fiabilidad. Aprobada y acusada (lineage `review-73bfdb3eb3b79712`), sin hallazgos.
- **L6 (2026-12-21):** el usuario no quiere subir todavía. Literal: «no , vamos a aprovechar para solucionar mas fallos». En la lista de pendientes eligió Gastos y Reportes, el orden de los tickets y las tarjetas autocreadas. Sobre la sesión: «lo de la sesion que se cierra  por ahora no me parece malo perse , como mucho podriamos dar un mensaje ams concreto». S3 se aplica también a S4–S7. Un explorador mapea las cuatro antes de decidir cómo hacerlas.
- **L7 (2026-12-21):** el mapa confirma que ninguna necesita migración. Tarjetas: desde V44 ya existe la marca `creada_desde_factura`, pero el aviso solo sale en el banner de inicio, no al importar. Tickets: `findAllActivos` y `findByEstadoCotejo` no ordenan, así que salen los más antiguos primero. Ruta: T6 va a un escritor (motivo: trabajo en paralelo con T8-web y T9, con superficies separadas); T7 y T8-api esperan a que termine, porque Maven y la BD de pruebas no admiten dos ejecuciones a la vez.
- **L8 (2026-12-21):** T9. El aviso de sesión caducada sí aparece en producción: comprobado en la demo, con el texto antiguo. El primer rojo de la prueba era una carrera de la propia prueba: el efecto del login de la primera carga se quedaba la marca y la segunda navegación descartaba el aviso. Dos hipótesis descartadas: el orden de suscripción del Toaster y el doble efecto de StrictMode. Se arregló la prueba (la marca se pone con `addInitScript`) y solo cambia el texto. Queda una hipótesis sin confirmar sobre por qué se cierra la sesión al redesplegar: dos refrescos de token concurrentes (`auth-provider` y `api-client`) en los que el segundo recibe 400. No se toca: el usuario solo pidió el mensaje.
- **L9 (2026-12-21):** el escritor entregó T6. Cambios de comportamiento que hay que contar:
  - La búsqueda de la tabla de Gastos usa ahora el `q` del servidor, que también busca en concepto original y referencia.
  - En Validación, la casilla de la cabecera marca solo la página visible. Sigue siendo solo local.
  - Las sumas son exactas en decimal.
  - La web nueva necesita el backend de la misma versión: sin `/operaciones/resumen` ni `ticketsPorEstadoCotejo`, Gastos y el informe de Cotejo no tienen datos. En la guía, desplegar primero el backend.
  - `/operaciones/resumen` no se ha probado contra datos reales: la BD local no tiene operaciones. Queda para la demo.
- **L10 (2026-12-21):** comprobación final y revisión de T6–T9.
  - Batería del backend: 0 fallos y 0 errores (informes de surefire).
  - Regresión web: 73 de 74 en la primera pasada. El fallo, `migas.spec.ts:68`, era del servidor de desarrollo huérfano («Jest worker encountered 2 child process exceptions»): tras reiniciarlo pasa 6 de 6. La segunda pasada completa, con el servidor nuevo, da 74 de 74.
  - RDD: assess dio web `high` (autenticación en `auth-provider.tsx`) y api `medium`. El usuario aceptó las dos revisiones; las dos salieron aprobadas y acusadas (lineages `review-ff46fdf870654ef3` web y `review-b18bc8954fea8013` api).
  - Avisos no bloqueantes, comprobados:
    - R3-002: una clave nula en los tickets por estado no puede darse, porque `estado_cotejo` es `NOT NULL` con `CHECK` desde V5.
    - El error del resumen de Gastos muestra la pantalla de error, no ceros.
    - El informe de Cotejo se queda sin datos con un backend antiguo: la guía debe decir que se despliegue antes el backend.
    - `collate` es propio de SQL Server, que es la BD en todos los entornos.
    - La selección de Validación entre páginas es solo local y cosmética.
- **L11 (2026-12-21):** diagnóstico de los peajes sin cotejar, a partir de capturas de producción y del CSV de operaciones. Faltan tres facturas de Moeve de noviembre (AF8350000000… y dos 2026-724-…): en noviembre hay 0 peajes con tarjetas de combustible (en octubre, 241). Los tickets del 15/12 esperan a las facturas de diciembre. Tres tickets del 3/11 son peajes subidos como combustible: el aviso de la App no saltó porque los tickets de Bizkaia no dicen «peaje» ni «autopista» («63-Usaldebiet», «IBILBIDEA/RECORRIDO»). Mensaje para el departamento en `MAILS/MENSAJE-PEAJES-2026-12-21.txt`. El usuario aceptó S8 y S9: «vale». Pendiente para después: filtros por columna en Operaciones; buscador y filtros en Préstamos.
- **L12 (2026-12-21):** comprobación y revisión de T10 a T12.
  - Backend: 817 tests, 0 fallos, 3 omitidos.
  - App: 14 de 15. `alta-vehiculo-app` necesita el backend real.
  - RDD, todas aprobadas y acusadas: api `review-6bfa5569d2a2ae1d`, pwa `review-b37f7fabc8ffe117`, web `review-2bd0206061708a2d`, y el tramo acumulado de la web `2fd6cc0..da784bc` con cuatro lentes (`review-ad8fa68dc2110c5c`), que pidió el hook.
  - Avisos comprobados:
    - Un ticket de tipo Peaje nunca llega a la regla nueva, porque `validarLinea` sale antes.
    - Un peaje pendiente no se queda así para siempre: `escalarTicketsAntiguos` lo pasa a SIN_COTEJAR_1_MES a los 30 días.
    - La web nueva depende del backend de la misma versión: en la guía, desplegar el backend primero.
- **L13 (2026-12-21):** el usuario autorizó subir a la demo: «mm vale adelante».
  - `main` avanzó sin merge en los tres repos y se subió: api `492cac4`, web `b39635a`, pwa `b9fe0fa`.
  - Dokploy desplegó el backend de la demo en unos 40 s. Vercel sirve la web nueva en `bills.z-innova.com`, y la App `b9fe0fa` está READY en producción. `curl` no la ve por el «Security Checkpoint» de Vercel.
  - La oficina no cambia: su backend se actualiza a mano y sus frontends salen de los forks de `dfersut` con «Sync fork».
  - Riesgo para la guía: si sincronizan los forks antes de actualizar el backend, Gastos y el informe de cotejo se quedan sin datos.
  - Tiempos en T5. Siguen sin hacer: subir la versión a 1.0.26, la guía y las novedades.
- **L14 (2026-12-21):** porcentajes con coma (web `877215c`, subido a la demo y comprobado: «15,4 %»).
  - Usuario: «prepara los documentos yo sigo a la espera de que diego me confirme».
  - Versión 1.0.26 en local, sin subir: api `8561ff1`, web `b6f17b5`, pwa `236f5cf`.
  - Guía `GUIAS/GUIA-ACTUALIZACION-2026-12-21.pdf` (5 páginas, TBM-2026-028; backend antes del Sync fork) y `GUIAS/NOVEDADES-2026-12-21.pdf` (3 páginas). Fuentes en `GUIAS/fuentes/*-2026-12-21.html`; generadas con Chromium sin desbordes.
  - Mensajes en `MAILS/MAIL-ENTREGA-v1.0.26.txt`.
- **L15 (2026-12-22):** el usuario pide que la v1.0.26 resuelva el cotejo de los Vía-T (S12, T15).
  - Medición con los 483 cargos de Vía-T de noviembre: con el mismo importe, el cargo es único en el 90 % de los casos a ±15 min, 86 % a ±30 y 74 % a ±120. Por eso el margen es de ±15 min.
  - Límite conocido: los tickets del 3/11 y del 26/11 que mandó el departamento no cuadran con ningún cargo de Vía-T; siguen como estaban.
- **L16 (2026-12-22):** revisión de las 30 incidencias de producción con capturas del usuario.
  - 24 son de diciembre, sin ninguna factura de diciembre importada. De las 6 anteriores, 5 tienen su operación en la factura.
  - #560 (gasolina, 23/11 06:59; cargo a las 09:38) se vinculó al lavado de las 08:55, y #561 (el lavado) se quedó con la gasolina.
  - #872 (Valdevilla, 18/11 18:34) no casó con la operación 55000, que es de las 18:33 y tiene la misma tarjeta, litros e importe. Causa sin confirmar; posible ticket duplicado.
  - El usuario responde «si» a los tres cambios de S13 junto con el Vía-T.
- **L17 (2026-12-22):** RDD de T15 y T16 (riesgo medio, consentimiento dado): aprobado y acusado hasta `32ab488`.
  - R3-001 (crítico: una anulación podía perderse al filtrar por producto) no se reproducía: `idsAnuladas` busca la pareja en toda la factura. Queda fijado con `cargoAnuladoDeOtroProducto_noEsCandidato`, y las anulaciones se quitan ahora antes del filtro.
  - Guía, novedades y correo de la v1.0.26 actualizados; el correo ya no dice que falten «tres» facturas de noviembre.
  - Los vínculos cruzados que ya existen en producción (#560 y #561) no se corrigen solos: desvincular los dos y volver a vincular.
- **L18 (2026-12-22):** causa del #872 confirmada con capturas: el #717 (27/11 00:00, 45,03 €, 25,03 L) tiene la operación 55000, que es la del #872; la suya, la 55003, está libre. Por el código, el cotejo automático no puede haberlo hecho (busca en ±2 h y habría abierto incidencia): fue un vínculo a mano, que el servidor acepta sin comprobar los datos.
  - En producción lo corrige la oficina: desvincular el #717, vincularlo a la 55003 y vincular el #872 a la 55000.
  - El usuario acepta el aviso (S14): «vale». Es solo de la web; el servidor sigue aceptando el vínculo.
  - Dos pruebas antiguas confirman ahora el aviso: `v1024-verif.spec.ts` P2 y `flujos.spec.ts` (esta última, de recorrido contra la demo, sin ejecutar).
- **L19 (2026-12-22):** RDD de T17 (riesgo medio, consentimiento dado): web `39c2519` aprobado y acusado (`review-56df060eea807171`). Avisos no bloqueantes:
  - R3-002: desde Operaciones se compara el ticket entero porque esa ventana vincula el ticket entero, no una línea.
  - R3-003: ADMIN y GESTOR pueden leer el margen; si la lectura falla se usa el 5 %.
  - R3-001 y R3-004: faltan pruebas de los avisos por línea y de los límites exactos (litros y 24 h). Sin hacer.
- **L20 (2026-12-22):** v1.0.26 en la demo por orden del usuario («si , pasalo por las pruebas y lueco con chrome comprueba en la demo»): api `8b2ec63`, web `c25f34c`, pwa `236f5cf`.
  - Fallo de T17 visto en la demo: el listado no enviaba el importe antes del descuento y el aviso saltaba con la operación correcta. Ahora `OperacionDTO.importeAntesDeDescuento` (`OperacionResumenIT`, rojo y verde). RDD de los dos commits aprobado y acusado.
  - Pruebas: 628 unitarias, 199 de BD (3 omitidas), regresión web 81, API 46, App 20 (4 omitidas) y 15, admin 29. Recorrido web: 63 bien, 1 omitida y 2 en rojo («NaN €» en Operaciones).
  - Chrome, con un ticket como el #717: avisa con la del 18/11, cancelar no vincula, la del 27/11 entra sin aviso. Ticket de prueba borrado.
  - `cotejo-matriz.spec.ts`: cuatro casos esperaban la regla anterior a S13; ahora sus tarjetas tienen un cargo posterior.
  - **Pendiente, fallo antiguo del lector de Moeve:** en BA72400000722607, 47 líneas «OTRAS COMPRAS» sin importe (46 son «REDUCIDO», IVA 10 %; unos 271 € frente al Excel de Moeve). Además `totalFactura` queda en 54.547,64 € (solo la fila del 21 %) y el PDF dice 54.818,80 €; por eso no salta el aviso de descuadre. Combustible y peajes: 0 diferencias.
- **L21 (2026-12-22):** T18, por orden del usuario («si arreglalol»).
  - Causa: Moeve parte el concepto en varias líneas y el lector guardaba la operación al leer la primera; el segundo bloque «RESUMEN IVA» (10 % y 4 %) está en otra página y no se leía.
  - La misma causa afectaba al combustible en el formato antiguo (enero y febrero): «DIESEL» / «OPTIMA» quedaba sin litros ni importe (59 y 57 repostajes en dos facturas). Puede explicar los DIESEL a 0 € de febrero en producción; sin comprobar allí.
  - Lector anterior y nuevo con 62 facturas reales y de prueba: 12 cambian, ninguna queda con líneas sin importe y las operaciones que ya tenían importe lo conservan (solo cambia el nombre de la estación, que llevaba pegado un trozo del concepto anterior). BA72400000722607: 1001 operaciones y 54.818,05 €, igual que el Excel de Moeve; total 54.818,80 €.
  - RDD (riesgo medio, consentimiento dado): api `6de5bf3` y web `067822a` aprobados y acusados. Sugerencias sin hacer: limitar el filtro de filas repetidas a bloques distintos y probar el guion en el detalle de la factura.
  - Sin arreglar: en el formato de enero y febrero hay operaciones que el lector no reconoce y se pierden enteras (la suma queda entre 2.000 y 3.300 € por debajo del total en cuatro facturas; por ejemplo «GNA. SEM PB» / «95»). El aviso de descuadre al importar sí salta.
- L22 (22/12, «si»): arreglo del lector de Moeve subido a la demo (api `eee1937`, web `067822a`). Comprobado allí importando BA72400000332159 (id 40189): 1104 operaciones, ninguna sin importe, suma 77.449,48 € y total 77.450,76 €. `recorrido-web` 65 bien y 1 omitida (antes 2 en rojo por «NaN €»); pruebas web de la v1.0.26, 15 de 15.
- L23 (22/12, «si no rompe el resto ,si»): formato de Moeve de enero y febrero arreglado (`5504922`).
  - Causa: `P_OP_LINE` solo aceptaba una lista cerrada de conceptos; se perdían 439 operaciones en cuatro facturas (276 peajes de autopista, 122 de gasolina, 37 de otras compras y 4 de AdBlue). Ahora acepta cualquier concepto y une el octanaje suelto («GNA. SEM PB» / «95»).
  - Comparación con las 62 facturas: 58 idénticas; las otras 4 suman exactamente su total y no pierden ninguna operación (en 45 se corrige solo el nombre de la estación, que arrastraba el de la operación perdida).
  - Pruebas: 634 unitarias y 199 de BD, 0 fallos, 3 omitidas. RDD medio, con consentimiento: aprobado y acusado (`review-bbe6ee63c65d66da`); sugerencia sin hacer: prueba de una línea que no sea operación.
  - Visto y no tocado: en las líneas con 4 valores y sin descuento, `dtoTotal` queda igual al importe, así que el importe antes de descuento sale al doble. Es anterior a este cambio.
