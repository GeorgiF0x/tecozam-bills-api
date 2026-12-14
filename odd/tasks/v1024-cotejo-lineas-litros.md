# v1.0.24: cotejo por línea y por litros, margen configurable y tarjetas nuevas

Objetivo: que los tickets que suben los operarios se coteja bien en la práctica. Hay que cubrir los tickets de varias líneas, una tarjeta distinta o cambiada, las diferencias de precio por descuentos y las lecturas erróneas del OCR, y que los administradores puedan ajustar el margen.
Rama: `feat/v1024-cotejo-lineas-litros` en api (y en web si hace falta). Entrega: ask-on-risk. Tests: JUnit e IT con `MSSQL_BD=<bd> ./test-bd-cliente.sh`; Playwright `tests-e2e` (regresion-api, cotejo-matriz, recorridos).

## Specs

- **S1. Margen configurable por los administradores.** Miriam: «estaría bien que pudiéramos modificar el margen por si en algún momento da algún fallo». Usuario: «sobre quien , solo admin».
  - Campo en Configuración, editable solo por ADMIN.
  - Tolerancia de importe en %, con un 5 % por defecto y un rango del 1 al 15 %.
  - Al cambiarlo, las incidencias automáticas de precio se recalculan al «Re-cotejar». Las marcadas o revisadas a mano no se tocan.
- **S2. Cotejar también por litros.** Usuario: «vale la idea que me han propuesto es cotejar con loss litros tambien , dime si lo ves bien». Aprobado («si , me parece bien»):
  - Los litros (±0,02 L) son el primer desempate entre las candidatas de la misma tarjeta, antes que el importe y la hora.
  - Clave de respaldo cuando la tarjeta del ticket no tiene operación, o el ticket no tiene tarjeta:
    - se busca en la misma ventana de ±2 h por litros (±0,02 L) en las operaciones de combustible;
    - si hay una sola candidata, se vincula con la incidencia nueva «Tarjeta distinta» para confirmarla con un clic. No se marca COTEJADO directamente.
    - Caso real: ticket #537 de Tiago, 27/11 14:50, 45,00 L, operación 1214713 en la tarjeta 4141.
  - El importe se sigue comprobando después del emparejamiento (PRECIO_NO_CONCUERDA, que ya acepta el importe antes del descuento).
  - Los tickets sin litros (tienda, lavado, peajes, OCR sin litros) siguen usando el importe.
- **S3. Aviso de tarjetas nuevas creadas al importar una factura.** Aprobado con la propuesta. Al importar una factura se crean tarjetas nuevas sin aviso (caso real: Repsol cambió la 3606 de Tiago por la 4141, se creó sola y nadie se la asignó). Hay que:
  - marcarlas en el maestro;
  - avisar en la web;
  - sugerir el trabajador por la matrícula o el conductor que trae la factura (por ejemplo, «T.GOUVEIA / TIAGO GOUVEIA»);
  - quitar la marca al asignarla o revisarla.
- **S4. Comprobación de OCR más estricta.** Aprobado. Hoy `TicketLineaPlausibilidadValidator` solo avisa si litros × precio/L se desvía más de un 15 % del importe, y un dígito mal leído (≈2 %) pasa. Cambios:
  - tolerancia de céntimos: el mayor de 0,10 € o el 1 %;
  - el AdBlue por unidades (ECO BLUE 1 × 18,00 €) no debe avisar de «precio/litro fuera de rango».
- **S5. Tickets con varias líneas.** Usuario: «hay casos donde falla por diferencia de precio pero no es por umbral si no porque por un lado el importe de la factura es el total y por el otro lo desglosa en combustible + adblue , osea hay que pareparar para estos casos donde haya varias lineas en el tiket» y «osea hay que preparar para varias no solo 2 en caso de que haya casos con mas». Elección: «Enlace por línea (Recomendado)».
  - Cada línea del ticket, con cualquier número de líneas, se coteja con su propia operación (producto, litros, importe y hora). Las facturas separan el mismo repostaje en una operación por producto; Repsol lo hace con la misma referencia y la misma hora.
  - Caso real: ticket de 87,75 € con gasóleo 37,52 L / 69,75 € y ECO BLUE 1 u / 18,00 €, enlazado a una sola operación de 61,12 € y en PRECIO_NO_CONCUERDA.
  - El ticket queda COTEJADO cuando todas sus líneas cuadran. Una línea sin operación o con discrepancia deja el ticket en INCIDENCIA, indicando qué línea.
  - Las operaciones enlazadas a una línea cuentan como usadas (exclusividad) y aparecen cotejadas en Operaciones.
  - Desvincular, y borrar o reimportar una factura, limpian también los enlaces de las líneas.
- **S7. Actualización de seguridad de Next.js.** Pregunta: «¿La meto en la v1.0.24?». Respuesta del usuario: «Sí, en la v1.0.24 (Recomendado)». La web y la App pasan de Next.js 16.4.2 a 16.4.6.
- **S8. Aviso de ficha parecida al dar de alta un operario de la App.** Caso real de Jorge Espadas: dos tarjetas asignadas que no le salen en la App, porque el alta del usuario creó una segunda ficha de trabajador (los apellidos no coincidían exactamente) y las tarjetas estaban en la del maestro. Propuesta: «¿Quieres que prepare para la próxima versión el aviso al dar de alta un usuario de la App cuando ya existe un trabajador con un nombre parecido?». Usuario: «lo podemos hacer apra esta aun no he enviado nada».
  - Al crear el operario, si el alta fuera a crear una ficha nueva y hay fichas parecidas, la web avisa y deja elegir entre «Usar esta ficha» y crear una nueva.
  - Supuesto: «parecido» es el mismo primer nombre y al menos un apellido en común, sin distinguir mayúsculas ni tildes. Solo cuentan las fichas que cumplen las tres condiciones siguientes. Las inactivas salen, marcadas como «Ficha inactiva».
    - no están borradas;
    - no tienen un usuario de la App vigente (uno borrado no ocupa la ficha);
    - no tienen otro DNI (decisión del 14/12, la misma regla del resolver).
  - El backend acepta `trabajadorId` en el alta y enlaza esa ficha. Responde:
    - 404 si no existe o está borrada;
    - 409 si ya tiene un usuario de la App vigente;
    - 400 si el DNI no coincide.
  - Si la comprobación falla (por ejemplo, contra un backend antiguo), el alta sigue como antes.
- **S9. Aviso de ficha parecida también en la importación masiva de usuarios.** Usuario, sobre los huecos que quedaban: «- La importación masiva de usuarios sigue creando fichas sin este aviso. ... son huecos que podemos cubrir asique hagamoslo».
  - Supuesto: la importación (Excel o PDF con IA) no se para. Cuando una fila de operario de la App crea una ficha nueva y ya hay fichas parecidas (la regla de S8), el usuario se crea igual y el informe lo avisa. El aviso nombra la ficha nueva y las parecidas, e indica que se fusionen en Datos maestros, Trabajadores si son la misma persona.
  - Lo enseñan los dos diálogos de importación. Contra un backend sin avisos, los diálogos siguen como antes.
- **S10. Una ficha, un usuario de la App vigente, también con dos admins a la vez.** Usuario: «- Si dos administradores enlazan la misma ficha a la vez, la base de datos no lo impide. Es muy improbable y antes ya podía pasar.  son huecos que podemos cubrir asique hagamoslo».
  - El alta bloquea la fila de la ficha en la base de datos antes de comprobar si ya tiene usuario, y la mantiene bloqueada hasta el final de la transacción. Si llegan dos altas a la vez sobre la misma ficha, la segunda espera y recibe 409 (con la ficha elegida).
  - Supuesto: si el alta normal, sin elegir ficha, encuentra por nombre exacto una ficha que ya tiene un usuario de la App vigente, crea una ficha nueva en vez de compartirla. Antes la compartía, y cada operario veía las tarjetas y el PIN del otro. Vale para el alta web, para la importación y para `activar`.
  - Sin migración ni índice único: en la base de datos del cliente puede haber ya fichas compartidas, y la migración no podría crear el índice.
- **S6. Entrega.** Versión 1.0.24 en los tres sitios: `app.version`, `WEB_VERSION` y `APP_VERSION`. Guía de actualización para Diego, con las migraciones que Flyway aplica solas, y novedades para el departamento.

## Tasks

- [x] T1 (S2, S5, S4, S1 en el backend): commits ef71667 y 41d5000. cotejo por línea y por litros, «Tarjeta distinta», margen leído de la configuración y validador de OCR. Migración V43. Ruta: delegada (Writer trigger a, en paralelo con T2; superficie `ticket/**`, `factura/infrastructure/persistence/OperacionRepository`, `admin/**` de configuración).
- [x] T2 (S3, backend): commit 8ba6187, merge bd76302. marca de tarjeta creada desde factura, sugerencia de trabajador y endpoint de aviso. Migración V44. Ruta: delegada en un worktree (Writer trigger a; superficie `tarjeta/**`, `factura/application/FacturaService`).
- [x] T3 (S1, S2, S3, S5, web): commit web dc40bd3 en `feat/v1024-cotejo-lineas`. Incluye los enlaces por línea en el detalle del ticket, la etiqueta «Tarjeta distinta», el margen en Configuración, y el aviso y la marca de tarjetas nuevas. Ruta: delegada (Writer trigger a, en paralelo con el verificador del backend). Riesgo: ítem 3 (`VincularDialog` e `invalidarCotejo`, que son compartidos). Verificador web en marcha.
- [x] T4 (S1, S2, S3, S5, pruebas): commit web 5d07329, `regresion/api/cotejo-v1024.spec.ts` con 10 casos. Contra un backend v1.0.24 local, `regresion-api` da 41/41 en dos pasadas seguidas. Ruta: delegada (Writer trigger a, en paralelo con T3).
- [x] T6 (S2, S5, backend): corrección de los bloqueantes del verificador, en 4c2a6d2 (B1–B3, A1, A5) y 02f1195 (N1, N2, V1–V3). Suite 735/735, `regresion-api` 41/41 contra el backend local en 4c2a6d2 y recheck final sin bloqueantes. Ruta: delegada (Writer trigger a). Riesgo: ítem 3.
- [x] T7 (S5, S1, web): corrección del bloqueante P1 y de los avisos P4 y P10 en el commit web 89182d3, con las sondas del verificador como regresión. Ruta: inline.
- [x] T8 (S7): Next.js 16.4.6. Commits: web 405df9b; PWA f3dae49 en la rama `feat/v1024`. Ruta: inline.
- [x] T5 (S6): versión, guía TBM-2026-026 y novedades del 14/12. Subido a main y a la demo: api 5df0f96, web b923a33 y PWA 94bc7c7. Contra la demo, las cinco baterías dan 185 en verde y 5 omitidas (huella, OCR real y datos que la demo no tiene). Ruta: inline; la guía, delegada.
- [x] T9 (S8): aviso de ficha parecida, con `GET /api/trabajadores/parecidos` y `trabajadorId` en el alta (api), el diálogo en «Nuevo operario» (web), tests y guías. Commits en `feat/v1024-ficha-parecida`: api 7773e46, 9d56045 y 09c05e9; web 2956a92 y 95cf3ac. Ruta: inline. Riesgo: ítem 2 (decide qué ficha, y con ella qué tarjetas y PIN, ve el operario), con verificador independiente y RDD. En main y en la demo: api 8760f43 y web 95cf3ac.
- [x] T10 (S10): bloqueo de la ficha en el alta y ficha nueva si la encontrada ya tiene usuario (api). Commits api 4681946 y 1bfc3cc (W1). Ruta: inline. Riesgo: ítems 2 y 4 (qué ficha ve el operario; concurrencia).
- [x] T11 (S9): avisos en el informe de la importación de usuarios (api y web) y guías. Commits: api 6bb462c y web 4319669, en `feat/v1024-huecos-ficha`. Ruta: inline.

## Log

- **L1 (2026-12-14):** petición original del usuario, literal:
  - «si , me parece bien ademas , h:\\TECOZAM\\Tickets\\image.png aqui nos confundimos en algo y esque hay casos donde falla por diferencia de precio pero no es por umbral si no porque por un lado el importe de la factura es el total y por el otro lo desglosa en combustible + adblue , osea hay que pareparar para estos casos donde haya varias lineas en el tiket»
  - «osea hay que preparar para varias no solo 2 en caso de que haya casos con mas»
- **L2:** contexto.
  - El ticket guarda las líneas (`TicketLinea`: producto, litros, precio/L, importe, hora), pero solo un enlace (`Ticket.operacionCotejada`).
  - En la factura Repsol A261211885 el descuento de 14 cts/L va en cada operación (columna «Bonif.»). El «COMPLEMENTO CAMPAÑA» (−222,13 €) solo va en el total.
  - Se ha visto que el backend del cliente ya está en 1.0.23: las observaciones salen en dos líneas.
- **L3 (2026-12-14):** backend terminado.
  - T1: 696/696; T2: 693/693.
  - Las dos juntas (bd76302): 721/721 sobre una BD nueva en la que Flyway aplica V43 y V44.
  - Decisiones de T1 que hay que tener presentes:
    - el respaldo por litros solo actúa si ninguna línea tiene candidata de su tarjeta;
    - el AdBlue con litros ≤ 1 no compara litros;
    - el GET de `/api/admin/configuracion-import` deja fuera a CAMPO (la App no lo usa);
    - el PUT pasa a ser parcial.
  - En marcha: el verificador independiente del backend y la web (T3).
- **L4 (2026-12-14):** T3 terminada en la web, commit dc40bd3.
  - Comprobaciones: `tsc` OK, `regresion-web` 35/35 (12 casos nuevos en `v1024.spec.ts`) y `build` OK al segundo intento (el primero paró con `SecurityFatalError`).
  - El `eslint` da 1 error, que ya estaba en la base: `set-state-in-effect` en `tickets/page.tsx`.
  - Assess de la RDD: medium/under_budget, 649 líneas → se revisará por la regla del proyecto, después del verificador web.
  - Pendiente: T4 (matriz ampliada contra un backend v1.0.24 local, en marcha).
- **L5 (2026-12-14):** T4 terminada, commit 5d07329.
  - Contra el backend `85f038c` en local (BD `tecozam_v1024_e2e`), `regresion-api` da 41/41 dos veces; los 19 casos antiguos de la matriz siguen en verde.
  - Una BD nueva de Flyway no trae ningún centro de coste: hay que crear uno por la API, y está apuntado en el README.
  - `factura-moeve-cotejo` no borra sus tickets ni sus tarjetas. Ya pasaba antes y no es de este cambio.
- **L6 (2026-12-14):** resultados de los verificadores independientes.
  - **Backend:** 3 bloqueantes, todos con sonda.
    - B1: el respaldo por litros vinculaba AdBlue con gasóleo.
    - B2: el dueño de la tarjeta no recupera su operación cuando el ticket TARJETA_DISTINTA llegó antes.
    - B3: el re-cotejo borra un enlace de línea hecho a mano.
    - Avisos: A1, regresión del multifoto (35 + 17,50 frente a 52,50, que en la 1.0.23 cotejaba), que se arregla con un respaldo por importe agregado; A5, N+1 en `lineas`, con `@BatchSize`.
    - Aceptado sin cambios: A2, vincular el ticket entero de varias líneas, que sirve para el caso agregado.
    - Aparcados: A6, `RepsolImportService` sin uso desde la web; A7, GASOIL.
    - A8 va a la guía: bajar el margen no reevalúa los tickets COTEJADO.
  - **Web:** 1 bloqueante, P1: el detalle se quedaba desfasado al vincular la última línea con un filtro de estado activo. Avisos:
    - P4: los COTEJADO antiguos de varias líneas salían con «Sin operación».
    - P10: con un backend 1.0.23, el PUT del margen apagaría el modo IA.

    Arreglados en 89182d3. `regresion-web` da 49/49 con Next.js 16.4.6 y `build` pasa a la primera.
  - El aviso de Next.js 16.4.2 llevó a la pregunta de S7.
- **L7 (2026-12-14):** correcciones del backend.
  - Primer recheck sobre 4c2a6d2: B1–B3 resueltos, pero salen dos fallos nuevos.
    - N1: el respaldo por el total tapaba una línea de AdBlue o de tienda sin operación.
    - N2: soltar un TARJETA_DISTINTA borraba los enlaces manuales.
  - Segundo y último lote, 02f1195: N1 se limita a una familia común; N2 suelta solo lo cogido por litros; V1 da prioridad a la operación anterior; V2 es una búsqueda dirigida en la subida OCR; V3 restaura el ticket si algo falla.
  - Recheck final: 22/22 sondas, sin bloqueantes. Quedan avisos de casos raros, para más adelante:
    - W1: el ticket queda sin operación principal con una línea manual tras reclamar.
    - W2: 45,00 frente a 45,01 L sin dueñas.
    - (b): dos combustibles cogidos por litros.
    - W3: «Re-cotejar» de 0,60 a 0,86 s con 40 TARJETA_DISTINTA.
  - Versión 1.0.24 en los tres sitios: api 8e650b2, web 66ac98e y PWA 94bc7c7.
  - Revisión RDD:
    - web aprobada, review-9f0b5979e9c51d68; el aviso de la contraseña del README se corrige en b923a33;
    - PWA aprobada, review-4ba30c36b9b59e18;
    - API en 4 tramos (A 6d61ef7..8ba6187, B1 cdba00e..ef71667, B2 ef71667..41d5000, D bd76302..02f1195), con consentimiento.
  - La guía TBM-2026-026 y las novedades del 14/12 están en `GUIAS/`. `npm audit` queda limpio de Next.js; siguen `cross-spawn` (crítica, Windows) y `zod` (alta), transitivas y fuera del alcance.

- **L8 (2026-12-14):** entrega en la demo.
  - El usuario contestó «Sí, súbelo a la demo».
  - Baterías contra la demo:
    - regresion-api 41/41;
    - regresion-web 49/49;
    - regresion-app 12/12;
    - recorrido-web 63, con 1 omitida;
    - recorrido-app 20, con 4 omitidas.
  - Falta: que Diego actualice el backend del cliente y haga «Sync fork», y enviar las novedades al departamento.

- **L9 (2026-12-14):** el usuario pide meter el aviso de ficha parecida en la v1.0.24: «lo podemos hacer apra esta aun no he enviado nada». Se abre S8 y T9; hay que rehacer la guía y las novedades antes de enviarlas.

- **L10 (2026-12-14):** T9 implementada.
  - Decisión añadida: el aviso no propone fichas con otro DNI, y el alta con `trabajadorId` rechaza un DNI distinto (400). Es la misma regla que ya aplicaba el resolver; `dniCompatible` se extrae de `porNombre`.
  - RED: los tests unitarios no compilaban sin `parecidos` ni `trabajadorId`. El spec web contra la demo (código antiguo) da 3 fallos y 2 pasan. Los dos tests del DNI se escribieron junto con el arreglo, sin RED aparte.
  - GREEN:
    - TrabajadorServiceTest 8/8 y UsuarioCampoServiceTest 10/10;
    - suite completa 743/743 contra SQL Server;
    - contra el backend y la web locales, `regresion-api` 42/42 (incluye `ficha-parecida.spec.ts`: aviso, enlace a la ficha del maestro, la tarjeta en mis-tarjetas y el 409) y `regresion-web` 54/54 (incluye los 5 casos del diálogo).
  - Guías: `NOVEDADES-2026-12-14` pasa a 3 páginas (punto 06 nuevo) y `GUIA-ACTUALIZACION-2026-12-14` lleva la tarjeta del aviso. No hay migración nueva.

- **L11 (2026-12-14):** verificador independiente de T9, sin bloqueantes y con los cuatro puntos de S8 cumplidos. Avisos:
  - **A1, arreglado:** un usuario borrado seguía ocupando la ficha, con un 409 falso al recontratar. Ahora `existsByTrabajadorIdAndEliminadoEnIsNull`. RED con el e2e contra el backend anterior, «la ficha vuelve a salir en el aviso».
  - **A2, aceptado:** sin UNIQUE en `usuarios_campo.trabajador_id`, dos admins a la vez pueden enlazar la misma ficha. El resolver ya lo permitía.
  - **A3:** S8 actualizada con la regla del DNI.
  - **A4, arreglado:** las fichas inactivas se marcan en el aviso.
  - **A5, fuera de S8:** `activar` y la importación masiva de usuarios siguen creando la ficha sin aviso.

  Sondas incorporadas:
  - `FichaParecidaProbeTest`, 6 tests;
  - en `ficha-parecida.spec.ts` (api): el 403 sin token y con el token de un operario, y la recontratación.

  GREEN: unitarios 8 + 10 + 6, `regresion-api` 42/42 y `regresion-web` 55/55 en local.

- **L12 (2026-12-14):** RDD de T9 con consentimiento («Revisar este cambio» en las dos).
  - api: review-99c8a98b1c489114, lentes de riesgo y fiabilidad, aprobada y reconocida.
  - web: review-59c3c51db7f2e73b, lentes de legibilidad y fiabilidad, aprobada y reconocida.
  - Avisos informativos de la web, sin corrección: el `catch` que deja seguir el alta ante cualquier error de la consulta (es intencionado por S8) y el estado del diálogo.
  - Suite del backend 749/749 tras las correcciones.
  - Falta el merge a main y la subida a la demo, con el permiso del usuario.

- **L13 (2026-12-14):** el usuario contestó «Sí, súbelo a la demo». Se suben a main: api 8760f43 y web 95cf3ac. Contra la demo, las cinco baterías dan 192 en verde y 5 omitidas (las mismas de L8):
  - regresion-api 42/42;
  - regresion-web 55/55;
  - regresion-app 12/12;
  - recorrido-web 63, con 1 omitida;
  - recorrido-app 20, con 4 omitidas.

  Falta que Diego actualice el backend y haga «Sync fork», y enviar las novedades (ya con el punto 06) al departamento.

- **L14 (2026-12-14):** el usuario pide cubrir los dos huecos que quedaban: «- La importación masiva de usuarios sigue creando fichas sin este aviso. - Si dos administradores enlazan la misma ficha a la vez, la base de datos no lo impide. Es muy improbable y antes ya podía pasar.  son huecos que podemos cubrir asique hagamoslo». Se abren S9, S10, T10 y T11.
  - Decisión: bloqueo de fila en vez de índice único, por los datos que ya pueda tener el cliente.
  - La fusión de fichas ya impide dos cuentas en la ficha que se queda (`validarConflictoUsuario`).

- **L15 (2026-12-14):** T10 y T11 implementadas.
  - **RED:**
    - los unitarios no compilaban sin `findByIdBloqueando`, `crearNuevo` ni `avisos`;
    - `AltaUsuarioCampoConcurrenteIT` sobre el código de main falla en «mismo nombre», porque la segunda alta compartía la ficha;
    - el e2e de API «un segundo operario con el mismo nombre exacto» falla contra la demo, que aún tiene el código anterior;
    - el bloque de avisos de la web falla contra la demo.
  - **Límite del IT:** el caso «ficha elegida» ya pasaba con el código anterior, porque SQL Server bloquea la lectura sobre el insert sin confirmar. La carrera exacta, en la que las dos comprueban antes de insertar, la fija el test unitario de orden: primero el bloqueo, después la comprobación y por último el guardado.
  - **GREEN:**
    - suite del backend 756/756 contra SQL Server, con `AltaUsuarioCampoConcurrenteIT` 2/2 y el aviso nuevo de `UsuarioImportServiceIT`;
    - `ficha-parecida.spec.ts` (web) 8/8 en local.
  - **Guías:** el punto 06 de las NOVEDADES y la tarjeta de la guía amplían el aviso, y caben en sus páginas.

- **L16 (2026-12-14):** verificador independiente de T10 y T11, sin bloqueantes. S10, S9 y S8 se cumplen. Con dos altas a la vez, la segunda espera unos 2,5 s y recibe 409 o una ficha nueva. `activar` también deja de compartir la ficha.
  - **W1, arreglado:** con varias fichas del mismo nombre exacto solo se miraba la primera, así que con la primera ocupada se creaba una tercera ficha. Ahora `TrabajadorResolver.candidatosPorNombre` las da todas, primero las del mismo DNI y luego por id, y el alta bloquea cada una y se queda con la primera libre. `parecidos` usa la misma regla.
    - RED: 2 fallos en `FichaUnicaUsuarioCampoProbeIT`.
    - GREEN: suite 765/765.
  - **W2, aceptado:** la importación es una sola transacción y mantiene el bloqueo de las fichas reutilizadas hasta terminar. Un alta suelta sobre esa ficha espera, y dos importaciones cruzadas podrían bloquearse entre sí. Es teórico y no está probado.
  - **W3, aceptado:** `parecidos` lee todas las fichas en cada fila de operario. Con el volumen actual no importa.
  - Sondas incorporadas:
    - `FichaUnicaUsuarioCampoProbeIT`, con 5 tests;
    - `ImportUsuariosFichaParecidaProbeIT`, con 4 tests;
    - los casos del diálogo PDF, en el spec web, que da 10/10 en local.

- **L17 (2026-12-14):** RDD de T10 y T11 con consentimiento («Revisar este cambio» en las dos).
  - api: review-397ad14329992844, lentes de riesgo, resiliencia y fiabilidad, aprobada y reconocida.
  - web: review-8ef594de52742ef6, lentes de legibilidad y fiabilidad, aprobada y reconocida.
  - Avisos informativos, sin corrección: el bloqueo durante la importación (W2), que `parecidos` se calcule antes del alta dentro de la importación, y sugerencias de los tests web.
  - El tramo 8760f43..64ed80a solo toca la documentación de la feature y no se revisa aparte.
  - Falta subirlo a main y a la demo, con el permiso del usuario.

- **L18 (2026-12-14):** el usuario contestó «Sí, súbelo a la demo». Subido a main: api 1e4b54f y web 2cf2597.
  - Contra la demo, las cinco baterías dan 197 en verde y 5 omitidas, las mismas de siempre:
    - regresion-api 43/43;
    - regresion-web 59/59;
    - regresion-app 12/12;
    - recorrido-web 63, con 1 omitida;
    - recorrido-app 20, con 4 omitidas.
  - Las guías de `GUIAS/` ya lo incluyen.

- **L19 (2026-12-14):** el usuario pide que W2 conste en las guías: «en las guias si , que lo tengan en cuenta y en la del departamento tambien para que lo sepan».
  - La guía de Diego lleva una nota en la página 3 y las NOVEDADES un párrafo en la página 3. Dicen tres cosas:
    - mientras dura una importación de usuarios desde Excel, el alta manual de un operario en una ficha que reutiliza espera unos segundos;
    - no conviene lanzar dos importaciones a la vez, porque muy de vez en cuando una puede fallar;
    - si falla, se repite, y los ya creados salen como «Ya existían».
  - Comprobado en el código antes de escribirlo: la importación desde Excel es una sola transacción (si falla, no guarda nada), mientras que la de PDF guarda fila a fila. En los dos casos repetirla no duplica, porque `existeYa` va por username.
