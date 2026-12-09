# Auditoría final de la aplicación y pruebas de regresión reutilizables

Objetivo: revisar backend, web y App de arriba abajo, corregir los fallos confirmados y dejar pruebas que se puedan relanzar ante cualquier error futuro, para cerrar el proyecto.
Rama: main en los tres repos, con commits por unidad. El push de los frontends lo confirma el usuario. Tests: JUnit/IT (`./mvnw test`), suite contra un esquema como el del cliente, y Playwright (`tests-e2e`).

## Specs

- **S1. Revisión completa.** Usuario: «quiero que revises la app a fondo de arriba abajo a ver si tiene fallos».
  - Cubre backend (cotejo, facturas, tickets, maestros, préstamos, auth), web de oficina y App.
  - Cada hallazgo se verifica antes de tocar nada. Solo se corrigen los confirmados, cada uno con su test.
- **S2. Pruebas reutilizables.** Usuario: «prepara test a poder ser reutilizables por si luego aparece otro error».
  - Un comando que pasa toda la suite contra una BD construida desde cero por Flyway, como la del cliente.
  - Una batería E2E (Playwright) de los flujos críticos que han fallado: alta de matrícula, importación de Moeve y Repsol, cotejo con descuento, ticket por OCR con textos largos, peticiones mal formadas y marcar facturas revisadas.
  - Credenciales y URL configurables, y limpieza de los datos que crea.
- **S3. Cierre.** Usuario: «vamos a terminar de una vez con esta app a ver si la cobramos ya».
  - Una única entrega final (v1.0.23) con todo lo corregido, su guía y la lista de lo que queda fuera.

## Tasks

- [x] T1 (S1): 4 revisiones en paralelo, solo lectura: cotejo/facturas, resto del backend, web y PWA. Ruta: delegada (Mapping trigger: unos 480 ficheros, fuera del presupuesto inline).
- [x] T2a (S1): unidad A, backend: seguridad, usuarios, maestros y préstamos. Rama main. Ruta: delegada. Commits 3fbd316, e9e5513 y la corrección e0bed71. Verificada; RDD A1 y A2 aprobada.
- [x] T2b (S1): unidad B, backend: cotejo, tickets y facturas, más el endpoint `desvincular` para la web. Worktree `../tecozam-bills-api-worktrees/cotejo`, rama `fix/auditoria-cotejo`. Ruta: delegada. Commits 62480be, e9b6638 y 173be10: suite 580/580 en BD Flyway. Merge 3c8ec99. Verificada sin bloqueantes; RDD aprobada.
- [x] T2c (S1): unidad C, App: sesión, fotos, formularios y DTO. Ruta: delegada. Commits 6614413, 86d68d6 y 7590b70: tsc y build OK, e2e 11/11 con la API simulada. Verificada; RDD aprobada.
- [x] T2d (S1): unidad D, web: OCR, fotos, totales, roles e invalidaciones. Usa el contrato de B14. Ruta: delegada. Commits d3acce0, ee3ead1 y 7e63eb6: tsc y build OK, e2e 17/17 con la API simulada. Retira el botón OCR y el centro de coste del ticket manual. Corrección cba9a10. Verificada; RDD aprobada.
- [x] T3 (S2): comando para pasar la suite contra una BD Flyway creada desde cero. Ruta: inline. Commits 1bd9c24 y 45b0337 (`MSSQL_BD`).
- [x] T4 (S2): batería E2E de flujos críticos (1bea2ef). Se le añaden `regresion/web` (18), `regresion/pwa/auditoria-app` (11) y `regresion/api/permisos-por-rol` (6fd4107). Contra la demo con el backend nuevo: `regresion-api` 12/12. Ruta: inline.
- [ ] T5 (S3): versión, guía y entrega. Ruta: inline. Guía (8 páginas) y novedades listas; los tres repos en main y en la demo, verificados de arriba abajo. Falta el envío al cliente.

Ruta de T2a-T2d: Writer trigger (a). Son cuatro unidades independientes, con superficies disjuntas, que se lanzan juntas en un turno. A y B comparten repositorio, así que B va en un worktree y cada una usa su propia BD (`MSSQL_BD`) para que no choquen `target/` ni los datos.

## Log

- **L1 (2026-12-08):** «no me han mandado mas detalle pero quiero que revises la app a fondo de arriba abajo a ver si tiene fallos asiquer evisa , prepara test a pdoer ser reutilizables por si luego aparec otro error y vamos a terminar de una vez cone sta app a ver si la cobramos ya»
- **L2:** contexto.
  - Se parte de la v1.0.23 en main: api 9a312c3, que incluye el descuento de Repsol.
  - Los frontends tienen la versión 1.0.23 sin subir: web 1d7437f, pwa 1c0749b.
  - Esta misma semana aparecieron fallos que la BD de desarrollo no mostraba: las CHECK y las longitudes de Flyway.
- **L3 (2026-12-08):** resultado de las revisiones.
  - Unos 90 hallazgos sin verificar, repartidos por unidad en el scratchpad de la sesión: `unidad-A-backend-seguridad.md`, `unidad-B-backend-cotejo.md`, `hallazgos-pwa.md` y `unidad-D-web.md`.
  - Lo más grave:
    - Endpoints sin rol: un token de la App lee los DNI, los préstamos y las tarjetas.
    - Alertas: `leer-todas` marca las de todos.
    - Un usuario borrado puede seguir entrando, y un username repetido entre oficina y campo da ADMIN.
    - El cotejo borra las observaciones del gestor.
    - Las incidencias resueltas sin operación se reabren.
    - La App cierra la sesión y pierde las fotos si el refresh falla por red.
    - En la web, el OCR va a un endpoint inexistente y la foto del ticket sale rota.
  - Quedan fuera, para la lista de entrega:
    - auditoría vacía;
    - concurrencia (`@Version` e índice único de la operación cotejada);
    - refresh único por usuario;
    - secretos por defecto;
    - `ValidacionTab` de Gastos.
- **L4 (2026-12-08):** verificación independiente.
  - Unidad A: 623/623 sobre main con B integrada (3c8ec99). Dos bloqueantes en `TrabajadorResolver`: el DNI con otro formato duplica al trabajador, y el informe de importación no coincide con el resolver.
  - Unidad B: sin bloqueantes. Quedan tres advertencias: empate en hora, concepto null en la IA y `asignadoA`.
  - App: sin bloqueantes. Aviso: la sesión caducada no borraba el perfil ni los recientes. Arreglado en pwa 7590b70, con su test en web d680740.
  - Web: un bloqueante, las observaciones salían en una sola línea. Arreglado en web cba9a10; regresión 18/18.
  - Tanda de corrección del backend (C1-C9): los dos bloqueantes de A, las tres advertencias de B, y además `precios:[null]`, la foto para CONSULTA, `isAdmin` heredado y rechazarse a uno mismo.
- **L5 (2026-12-08):** RDD.
  - Backend completo (9a312c3..3c8ec99, 2930 líneas): `lens_context_budget_exceeded`. Hay que partirlo en candidatos más pequeños.
  - Web (72569dd..cba9a10) y App (99bb7bb..7590b70): consentidas, 4 enfoques cada una, aprobadas y confirmadas (lineages review-a97f6670c572e41f y review-94d464d93544f399).
  - Avisos no bloqueantes:
    - web: comentario obsoleto en tickets, claves de `invalidar-cotejo`;
    - App: caché de sesión sin conexión, `api-client:136-148`, `utils:35-52`, atrás en `escanear` y página del PIN.
- **L6 (2026-12-08):** cierre técnico.
  - RDD del backend partido en candidatos aprobados y confirmados: script, B, A1, A2 y la corrección e0bed71.
    - La herramienta sigue viendo como pendiente el rango 9a312c3..HEAD de main entero, porque el merge 3c8ec99 junta dos tramos revisados por separado.
  - Backend subido a main (e0bed71) y desplegado en la demo: el endpoint `desvincular` responde.
  - Guía `GUIAS/GUIA-ACTUALIZACION-2026-12-08.pdf` (8 páginas) y `GUIAS/NOVEDADES-2026-12-08.pdf` (2 páginas) actualizadas con la auditoría y con la lista de lo que queda fuera.
  - Web (6fd4107 y el arreglo del test d38a09f) y App (7590b70) subidas a main con la confirmación del usuario y publicadas en la demo.
  - Contra la demo: `regresion-web` 18/18 y `regresion-app` 12/12 (tres pasadas, tras estabilizar la espera de la pantalla sin cámara).
  - Pendiente: enviar la guía a Diego y las novedades al departamento; después, que Diego aplique el backend y haga «Sync fork».
- **L7 (2026-12-09):** el usuario pide: «quiero asegurarme que al mandarles esta version llegue sin fallos prueba las 2 apps de arriba abajo tanto la de bills como fleet». Además pregunta por las pruebas de caja negra y blanca del cotejo.
  - Pruebas nuevas, reutilizables y contra el backend real:
    - `recorrido/web` (3 roles y flujos) y `recorrido/app` (todas las pantallas y un ticket con OCR real);
    - `regresion/api/cotejo-matriz` (19 casos de caja negra);
    - `CotejoCasosIT` y `FacturaImportTransaccionIT` (sondas del verificador).
  - Fallos encontrados y corregidos:
    - lector Moeve: tarjetas fantasma con la línea «Total matrícula» (api cb1410d);
    - aviso de alertas en crudo (api 03a56af);
    - `webauthnEnabled` devolvía el interruptor global (api 2096389);
    - últimos tickets en orden inverso y consulta de versión sin sesión (pwa 061ebc7);
    - pantalla protegida montada sin sesión (pwa feedd00);
    - rol CONSULTA enviado a la App, menús por rol, buscadores y textos sin tilde (web a6e3ccd, fce5687).
  - Configuración: la huella necesita `APP_WEBAUTHN_RPID` y `APP_WEBAUTHN_ORIGINS`. El usuario las puso en Dokploy; en la guía, paso 3b para el cliente.
  - Resultado final contra la demo (api 2096389, web 890c0d3, pwa feedd00):
    - regresion-api 31/31, regresion-web 23/23 y regresion-app 12/12;
    - recorrido-app 21/21 (2 saltadas a propósito);
    - recorrido-web 62/63 con una carrera de la prueba, corregida (5/5 tras el arreglo);
    - suite del backend 666/666.
  - RDD aprobada en todos los candidatos.
  - Pendiente:
    - enviar la guía a Diego;
    - decisiones del cliente: tarjetas prestadas en la App, `ValidacionTab`, auditoría vacía, refresh único por usuario y limpiar las tarjetas fantasma ya creadas.
- **L8 (2026-12-09):** el usuario dice: «lo de la huella por ahora lo desactivamos porque me dijeron que no lo querian».
  - Cambios:
    - backend: `app.webauthn.enabled` pasa a false por defecto y `/auth/campo/me` añade `biometriaDisponible` (api d067aa4);
    - App: la pantalla del PIN solo ofrece la contraseña si el servidor no tiene la huella (pwa 2db5a97);
    - pruebas: las de huella solo se lanzan con `E2E_HUELLA=1` (web ed531a2).
  - Reactivar: en el `.env`, `APP_WEBAUTHN_ENABLED=true` + `APP_WEBAUTHN_RPID` + `APP_WEBAUTHN_ORIGINS`. Ya no hay paso 3b en la guía; queda explicado en «Lo que queda fuera».
  - Verificación:
    - suite 668/668;
    - RDD aprobada;
    - en la demo, `biometriaDisponible: false`, recorrido-app 20/20 en dos pasadas y regresion-app 12/12.
    - Un error CORS durante el arranque del despliegue fue transitorio.

