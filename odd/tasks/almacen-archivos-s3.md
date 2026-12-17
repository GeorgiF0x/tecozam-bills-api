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
| T4 | S3 | Almacén S3 (AWS SDK v2) activable por configuración, con IT contra un servidor S3 (S3Mock) | hecha; verificador en curso | inline | ver L4 |
| T5 | S4 | Migración de disco a S3, con simulación | pendiente | inline | — |
| T6 | S5 | Documentación de activación | pendiente | inline | — |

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

