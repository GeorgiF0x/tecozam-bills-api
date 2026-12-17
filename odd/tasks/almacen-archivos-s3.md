# Almacén de archivos: carpeta permanente ahora y S3 preparado

Objetivo: que las fotos de los tickets y los PDF de las facturas no se pierdan al actualizar el servidor (opción 1, ya), y dejar listo un almacén S3 que se active con variables de entorno el día que Tecozam tenga cuenta, sin tocar la web ni la App.
Rama: `feat/almacen-s3` en api. Entrega: ask-on-risk. Tests: JUnit e IT con `MSSQL_BD=<bd> ./test-bd-cliente.sh`; el S3 se prueba contra MinIO (compatible con S3) en un contenedor local.

## Specs

- **S1. Opción 1 ahora y S3 preparado.** Contexto: el cliente no ve las fotos tras actualizar a la v1.0.24 (T1 de `revision-cliente-2026-12.md`). Opciones planteadas: 1) carpeta permanente en el servidor, 2) fotos en la base de datos, 3) almacenamiento externo (S3). Usuario: «mmm hacemos ahora la 1 , y preparamos el s3? aunque no tengo cuentas suyas ni nada».
- **S2. Opción 1: las actualizaciones no tocan los archivos.**
  - Diego recupera las fotos desde la copia `uploads-backup-v1.0.24` y confirma que el contenedor usa el volumen permanente `tecozam-uploads` en `/app/uploads`.
  - Al arrancar, el backend comprueba que puede escribir en el almacén y lo dice en el log: si no puede, con un error claro que diga qué revisar.
- **S3. S3 preparado y apagado por defecto.**
  - Por defecto (`app.storage.tipo=disco`) todo sigue igual que hoy.
  - Con `app.storage.tipo=s3` y sus variables (bucket, región, endpoint opcional, claves), las fotos y los PDF nuevos se guardan en S3 y la base de datos guarda `s3://bucket/clave`.
  - Las rutas de disco que ya hay en la base de datos se siguen leyendo del disco: conviven las dos.
  - Supuesto: S3 o compatible (AWS S3, Cloudflare R2, Wasabi, MinIO…). Azure Blob no es compatible con S3 y quedaría fuera.
  - Supuesto: incluye los PDF de las facturas, que están en la misma carpeta y corren el mismo riesgo.
- **S4. Pasar a S3 lo que ya está en disco.** Una operación de administrador, con simulación por defecto, que sube los archivos de disco a S3 y actualiza sus rutas. Informa de cuántos ha movido y de cuáles faltan en el disco.
- **S5. Documentación.** Cómo activar S3 (variables de entorno) y cómo comprobarlo, para la guía de Diego.

## Tasks

| ID | Spec | Qué | Estado | Ruta | Commit |
|---|---|---|---|---|---|
| T1 | S2 | Instrucciones a Diego: recuperar las fotos y confirmar el volumen | mensaje listo (`scratchpad/mensaje-diego-fotos.txt`) | inline | — |
| T2 | S2 | Comprobación del almacén al arrancar | hecha | inline | 11556d7 |
| T3 | S3 | `FileStorageService` también lee (`leer`), y `obtenerFotoLinea` lo usa; sin cambios de comportamiento | hecha | inline | 11556d7 |
| T4 | S3 | Almacén S3 (AWS SDK v2) activable por configuración, con IT contra un servidor S3 (S3Mock) | hecha y verificada | inline | a717db7, bfd4c6e |
| T5 | S4 | Migración de disco a S3, con simulación | hecha | inline | ver L5 |
| T6 | S5 | Documentación de activación | hecha | inline | ver L5 |
| T7 | S3 | Prueba contra Cloudflare R2 real (cuenta de pruebas del usuario) y región por defecto válida para R2 | hecha | inline | ver L10 |

Riesgo previsto:
- T4: ítem 2 (credenciales) e ítem 5 (dependencia nueva).
- T5: ítem 1 (cambia rutas guardadas).

Llevan verificador independiente y RDD.

## Log

- **L1 (2026-12-17):** petición del usuario: «mmm hacemos ahora la 1 , y preparamos el s3? aunque no tengo cuentas suyas ni nada». Antes había preguntado: «y si les hacemos un storage? de fotos o algo? no es mejor?».
- **L2 (2026-12-17):** mapa del código.
  - Escriben: `FileStorageService.saveFactura` y `saveTicketFoto`, que devuelven la ruta de disco guardada en `facturas.ruta_pdf` y `ticket_lineas.foto_url`.
  - Lee: `TicketService.obtenerFotoLinea`, con `Files.readAllBytes`.
  - Borra: `FileStorageService.borrarFactura`.
  - Los PDF de factura no se sirven por ningún endpoint; solo se guardan y se borran.
  - El `Dockerfile` crea `/app/uploads` con dueño `appuser`.
- **L3 (2026-12-17):** T2 y T3 en 11556d7.
  - `ComprobacionAlmacen` actúa en `ApplicationReadyEvent`:
    - registra un INFO si se puede escribir y un ERROR claro si no (ruta, que no se guardarán, qué revisar);
    - cuenta las rutas de `ticket_lineas.foto_url` y `facturas.ruta_pdf` que no están en el almacén (ERROR «faltan N de M»);
    - si no hay base de datos, deja un WARN y no rompe el arranque.
  - `FileStorageService` gana `leer`, `existe`, `comprobarEscritura` y `rutaConfigurada`. `obtenerFotoLinea` usa `leer`, y una foto ausente sigue dando 404.
  - RED: no compilaba sin `ComprobacionAlmacen` ni `leer`.
  - GREEN: ComprobacionAlmacenTest 4/4, FileStorageServiceTest 4/4, TicketServiceTest 88/88 y suite completa 774/774.
  - Mensaje para Diego (recuperar desde `uploads-backup-v1.0.24`, confirmar el volumen `tecozam-uploads` y hacer el «Sync fork» de la web) y dos preguntas para la oficina: `scratchpad/mensaje-diego-fotos.txt`.
- **L4 (2026-12-17):** T4 implementada.
  - Código y configuración:
    - `AlmacenS3` (`@ConditionalOnProperty app.storage.tipo=s3`) con el AWS SDK v2 2.39.2 (de nov. 2025), solo el cliente síncrono, sin netty.
    - `FileStorageService` reparte por el prefijo `s3://`: guarda en S3 si está activo, con la clave que reproduce las carpetas del disco. `leer`, `existe` y `borrarFactura` funcionan con los dos tipos de ruta.
    - Variables: `STORAGE_TIPO`, `STORAGE_S3_BUCKET`, `_REGION` (`eu-south-2` por defecto), `_ENDPOINT`, `_ACCESS_KEY`, `_SECRET_KEY` y `_PATH_STYLE`. Sin claves, usa las credenciales por defecto de AWS. Sin bucket no arranca, y el error dice qué variable falta.
    - `ComprobacionAlmacen` no comprueba una a una las rutas de S3: solo las cuenta.
  - Tests:
    - Escritos antes de la clase; el RED por compilación no se ejecutó aparte.
    - GREEN: AlmacenS3Test 6/6 y FileStorageServiceTest 8/8.
    - IT `AlmacenS3ServidorIT`, que solo se ejecuta con `S3_TEST_ENDPOINT`: 3/3 contra S3Mock (`adobe/s3mock` en local).
  - S3Mock en vez de MinIO: la imagen de MinIO ya no está en Docker Hub («repository does not exist»), y quay.io da 401.
  - Prueba de punta a punta, con el backend arrancado con `STORAGE_TIPO=s3` contra S3Mock:
    - el log de arranque dice «se puede escribir en s3://tecozam-fotos»;
    - `regresion-api` da 43/43, con 7 fotos y 4 PDF guardados en S3 y los 4 PDF borrados al limpiar;
    - `GET /api/tickets/lineas/1/foto` devuelve 200, `image/png` y 9799 bytes, con la firma PNG.
  - El jar pasa de 93,5 MB a 103 MB.
  - Suite completa en modo disco: 787, sin fallos y con 3 omitidos (el IT de S3, que solo se ejecuta con `S3_TEST_ENDPOINT`).
- **L5 (2026-12-17):** T5 y T6 hechas.
  - **Código de T5:**
    - `MigracionAlmacenService` y `POST /api/admin/almacen/migrar-a-s3?simular=true|false` (solo ADMIN).
    - Simula por defecto, no usa transacción y cambia la ruta con `WHERE id = ? AND <col> = <ruta anterior>`.
    - Sube una sola vez el archivo que comparten varias líneas, no borra el disco y cuenta errores sin pararse.
    - `FileStorageService` gana `copiarAS3` (la clave es la ruta relativa al almacén; si el archivo está fuera, va a `migrados/<nombre>`) y `s3Activo`.
  - **Tests:** RED, no compilaba sin el servicio. GREEN: MigracionAlmacenServiceTest 5/5 y FileStorageServiceTest 10/10.
  - **Prueba de punta a punta** sobre SQL Server real (BD `tecozam_migr`) y S3Mock:
    - en modo disco, `regresion-api` 43/43, que deja 7 fotos en disco; se borra una a mano. La migración responde 400 «El almacén S3 no está activo…».
    - Al rearrancar en modo S3, el log dice «faltan 2 de 16 archivos de disco» (16 líneas para 7 archivos).
    - Simulación: 14 por mover y 2 que faltan, sin cambios.
    - De verdad: 14 movidas; en la BD quedan 14 `s3://` y 2 de disco.
    - Repetida: 0 movidas y 14 ya en S3. La foto migrada devuelve 200 desde S3, y los archivos del disco siguen.
  - **T6:** `docs/almacen-archivos.md` (activar S3, permisos del bucket, mensajes del log y migración con curl).
  - **Suite completa:** 794, sin fallos y con 3 omitidos (el IT de S3).
- **L6 (2026-12-17):** el verificador independiente (T4 y T5) da S2 con disco, S3 y S4 como CUMPLE. Encuentra dos bloqueantes:
  - B1: con S3, el error de escritura decía «revisad el volumen montado en /app/uploads»;
  - B2: un `STORAGE_TIPO` desconocido (por ejemplo `aws`) pasaba a disco sin avisar.

  El usuario pregunta por R2 («lo suyo es montarlo en R2 no?»). La guía de Cloudflare para el SDK Java v2 (developers.cloudflare.com/r2/examples/aws/aws-sdk-java) pide región `auto`, path-style y `chunkedEncodingEnabled(false)`, porque si no falla la firma. Los buckets con jurisdicción `eu` usan el endpoint `https://<ACCOUNT_ID>.eu.r2.cloudflarestorage.com` (developers.cloudflare.com/r2/reference/data-location). Precio en developers.cloudflare.com/r2/pricing.

  Corrección en una sola tanda:
  - **B1:** el mensaje depende de `s3Activo()` (bucket, credenciales y endpoint STORAGE_S3_*).
  - **B2:** `FileStorageService.validarTipo` (`@PostConstruct`) solo admite vacío, `disco` o `s3`, sin distinguir mayúsculas.
  - **R2:**
    - `S3Configuration` con `pathStyleAccessEnabled`;
    - `chunkedEncodingEnabled(false)` y sumas de control `WHEN_REQUIRED` cuando hay endpoint compatible;
    - con la región vacía se usa la de por defecto.
  - **Avisos del verificador:**
    - migración: un `UPDATE` con 0 filas cuenta como error («la ruta cambió»), no como movida;
    - migración: para tras 10 fallos seguidos (`detenida`);
    - `AlmacenS3.leer` deja un WARN ante errores que no son «no existe»;
    - `ComprobacionAlmacen` captura cualquier `RuntimeException`;
    - documentación: `s3:ListBucket` y sección de R2.
  - **Sin cambios:** `simular=0/no/off` (es la conversión de Spring y la acción es explícita) y las colisiones en `migrados/` (los nombres llevan UUID).
  - **Tests:** RED, no compilaba (`detenida`); B1 y B2 ya los habían demostrado las sondas del verificador. GREEN: ComprobacionAlmacenTest 6/6, AlmacenS3Test 10/10, MigracionAlmacenServiceTest 7/7, FileStorageServiceTest 10/10 y AlmacenS3ServidorIT 3/3 contra S3Mock con los ajustes de R2.
  - **Suite completa:** 802, sin fallos y con 3 omitidos.
  - **Pendiente:** no se ha probado contra R2 de verdad, por falta de cuenta.
- **L7 (2026-12-17):** recheck del verificador sobre bfd4c6e, limitado a B1 y B2, con 4/4 sondas:
  - **B1 cerrado:** el mensaje habla de «bucket, credenciales y endpoint (STORAGE_S3_*)» con bucket inexistente, con S3 caído y sin claves.
  - **B2 cerrado:** «STORAGE_TIPO vale «aws»: tiene que ser «disco» (por defecto) o «s3».»
  - El verificador borró su carpeta temporal y la BD `tecozam_verif_s3`.
- **L8 (2026-12-17):** RDD de la rama, con consentimiento («Revisar este cambio»).
  - review-7baf4346638e3c38, con las lentes de riesgo, resiliencia y fiabilidad, queda aprobada y reconocida.
  - Aviso informativo, para más adelante: `MigracionAlmacenService.java:63` llama a `almacen.existe(...)` fuera del `try`, así que una ruta imposible de interpretar pararía la migración en vez de contarse como error.
- **L9 (2026-12-17):** el usuario contestó «Sí, súbelo». Subido a main (9526c8d).
  - La demo despliega el backend nuevo: la migración responde 400 «El almacén S3 no está activo», en modo disco.
  - Contra la demo, `regresion-api`, `regresion-web` y `recorrido-web` dan 169 en verde y 1 omitida, incluida «detalle de un ticket con foto: la foto se ve».
  - Pendiente: la cuenta R2 de Tecozam, para activarlo y probar contra R2 real.

- **L10 (2026-12-18):** prueba contra Cloudflare R2 real.
  - Petición del usuario: «deberiamos de probar el r2 con mi cuenta de cloudflare ? para ver si funciona bien ?». Se hace con su cuenta, no con la de Tecozam, con el bucket `tecozam-test` (jurisdicción `eu`) creado por el MCP de Cloudflare y un token «Object Read & Write» limitado a ese bucket. Las claves están en el `.env` del backend como `S3_TEST_*`.
  - Fallo encontrado: sin `STORAGE_S3_REGION`, el backend firmaba con `eu-south-2` y R2 lo rechaza: «The region name 'eu-south-2' is not valid. Must be one of: wnam, enam, weur, eeur, apac, oc, auto». Arreglo:
    - `AlmacenS3.region(region, endpoint)` usa `auto` si la región está vacía y el endpoint es de R2, y `eu-south-2` en los demás casos;
    - el valor por defecto en `application.yml` pasa a vacío;
    - la documentación lo explica.
  - Evidencia:
    - `AlmacenS3ServidorIT` contra R2, sin región: 3 errores antes (RED) y 3/3 después; con `S3_TEST_REGION=auto`, 3/3.
    - Backend local (perfil dev, sin `STORAGE_S3_REGION`): «se puede escribir en s3://tecozam-test».
    - `testigo-fotos.spec.ts` contra ese backend: 2 pasadas en verde, y la foto está en el bucket (`tickets/2026/12/ticket_50178_0_….png`, `image/png`).
  - La migración no se probó contra R2: la BD de desarrollo no tiene archivos en disco.
  - De paso: la BD de desarrollo `tecozam_bills` no tenía V43/V44 (Hibernate `update` no añade columnas NOT NULL a tablas con filas), y por eso fallaban 176 tests de integración por validación de esquema. Se aplicaron V43 y V44 a mano, sin tocar datos.
