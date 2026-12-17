# Almacén de archivos: fotos de tickets y PDF de facturas

El backend guarda dos tipos de archivo:
- las fotos de los tickets que suben los operarios desde la App;
- los PDF (o Excel) de las facturas importadas.

En la base de datos solo queda la ruta de cada archivo, en `ticket_lineas.foto_url` y `facturas.ruta_pdf`. La web pide la foto al backend, y este la lee del almacén.

Hay dos almacenes:

| Almacén | Cuándo | Ruta en la base de datos |
|---|---|---|
| Disco (por defecto) | `STORAGE_TIPO` vacío o `disco` | `./uploads/tickets/2026/12/ticket_…jpg` |
| S3 o compatible | `STORAGE_TIPO=s3` | `s3://bucket/tickets/2026/12/ticket_…jpg` |

Las dos clases de ruta conviven. Al activar S3, los archivos nuevos van a S3 y los que ya estaban en disco se siguen leyendo del disco, hasta que se migran.

## Disco: la carpeta tiene que sobrevivir a las actualizaciones

En el contenedor, el almacén es `/app/uploads`. Cada actualización borra el contenedor (`docker rm`), así que esa carpeta tiene que ser un volumen permanente:

```bash
docker run ... -v tecozam-uploads:/app/uploads tecozam-bills-api
```

Para comprobar que lo está, en la salida de este comando tiene que aparecer el volumen `tecozam-uploads` con destino `/app/uploads`:

```bash
docker inspect tecozam-api --format "{{json .Mounts}}"
```

## Qué dice el log al arrancar

Al arrancar, el backend comprueba el almacén y lo deja en el log. Es lo primero que hay que mirar después de una actualización:

| Mensaje | Significa |
|---|---|
| `Almacén de archivos: se puede escribir en /app/uploads` (o `s3://bucket`) | Todo bien. |
| `Almacén de archivos: están los N archivos de disco que apunta la base de datos` | No falta ninguno. |
| `ERROR … no se puede escribir en …` | Las fotos y facturas nuevas no se guardarán. Hay que revisar el volumen y sus permisos (dueño `appuser`) o, con S3, el bucket y las credenciales. |
| `ERROR … faltan N de M archivos de disco …` | La base de datos apunta a archivos que no están. Lo normal es que la copia de `/app/uploads` no se haya devuelto al contenedor tras actualizar. |
| `Almacén de archivos: N archivos están en S3` | Informativo: las rutas `s3://` no se comprueban una a una al arrancar. |

## Activar S3

Variables de entorno (en el `.env` del backend):

| Variable | Valor |
|---|---|
| `STORAGE_TIPO` | `s3`. Solo admite `disco` (o vacío) y `s3`: con otro valor el backend no arranca y lo dice. |
| `STORAGE_S3_BUCKET` | Nombre del bucket, que ya tiene que existir. Obligatoria: sin ella el backend no arranca y lo dice. |
| `STORAGE_S3_REGION` | Si se deja vacía, `auto` cuando el endpoint es de Cloudflare R2 (R2 no acepta otra) y `eu-south-2` (Madrid) en los demás casos. |
| `STORAGE_S3_ACCESS_KEY` y `STORAGE_S3_SECRET_KEY` | Claves de un usuario con acceso solo a ese bucket. Si se dejan vacías, se usan las credenciales por defecto de AWS (`AWS_ACCESS_KEY_ID`/`AWS_SECRET_ACCESS_KEY` o el rol del servidor). |
| `STORAGE_S3_ENDPOINT` | Vacío para AWS. Para un servicio compatible (Cloudflare R2, Wasabi, MinIO…), su URL. |
| `STORAGE_S3_PATH_STYLE` | `true` para MinIO y otros que no admiten el bucket en el nombre del host. |

Recomendaciones para el bucket:
- **Privado:** sin acceso público. Las fotos llevan matrículas y datos de trabajadores, y la web las pide siempre a través del backend.
- **Permisos mínimos del usuario:**
  - `s3:PutObject`, `s3:GetObject` y `s3:DeleteObject` sobre `arn:aws:s3:::<bucket>/*`;
  - `s3:ListBucket` sobre `arn:aws:s3:::<bucket>`. Sin este último, S3 responde «acceso denegado» en vez de «no existe» cuando falta un archivo.
- **Cifrado en reposo:** el que trae el bucket por defecto (SSE-S3) es suficiente.

Tras reiniciar, el log debe decir `Almacén de archivos: se puede escribir en s3://<bucket>`.

Azure Blob Storage no es compatible con S3 y no está soportado.

### Con Cloudflare R2

R2 es compatible con S3 y no cobra por descargar archivos. Pasos:

1. **Crear el bucket con jurisdicción europea.** En el panel: R2, crear bucket, Location, «Specify jurisdiction» y elegir `eu`. Así los archivos se quedan en la UE, que importa porque las fotos llevan datos personales. La jurisdicción no se puede cambiar después.
2. **Crear un token de API de R2** con permiso «Object Read & Write» limitado a ese bucket. El panel da un Access Key ID y un Secret Access Key.
3. **Configurar el `.env`:**

```
STORAGE_TIPO=s3
STORAGE_S3_BUCKET=<bucket>
STORAGE_S3_REGION=auto
STORAGE_S3_ENDPOINT=https://<ACCOUNT_ID>.eu.r2.cloudflarestorage.com
STORAGE_S3_ACCESS_KEY=<Access Key ID>
STORAGE_S3_SECRET_KEY=<Secret Access Key>
STORAGE_S3_PATH_STYLE=true
```

El `.eu.` del endpoint es obligatorio para un bucket con jurisdicción europea. Con un endpoint de servicio compatible, el backend aplica él solo lo que pide la guía de R2 para el SDK de Java: sin subida por trozos firmados y con sumas de control solo cuando hacen falta.

## Pasar a S3 lo que ya está en disco

Con S3 activo, un administrador puede migrar las fotos y los PDF que siguen en disco. Primero, siempre en simulación (no cambia nada):

```bash
curl -X POST "https://<backend>/api/admin/almacen/migrar-a-s3" -H "Authorization: Bearer <token de ADMIN>"
```

La respuesta cuenta:
- las fotos y facturas por mover;
- las que ya están en S3;
- las que faltan en el disco, con ejemplos.

Si cuadra, la migración de verdad:

```bash
curl -X POST "https://<backend>/api/admin/almacen/migrar-a-s3?simular=false" -H "Authorization: Bearer <token de ADMIN>" --max-time 0
```

- **Qué hace:** sube cada archivo y cambia su ruta en la base de datos, solo si nadie la ha cambiado entretanto. Las líneas de un ticket que comparten foto la suben una sola vez.
- **Qué no hace:** no borra nada del disco.
- **Repetirla es seguro:** salta lo que ya está en S3.
- **Errores:** si falla un archivo, se cuenta como error y se sigue con los demás. Tras 10 fallos seguidos (S3 caído, credenciales mal), se para y responde `detenida: true`. Se arregla la causa y se repite.
- **Si otro cambia una ruta mientras tanto:** no se pisa, y se cuenta como error.
- **Lo que falta en el disco:** se queda como está y no se puede recuperar desde aquí.

Después de migrar, no se debe volver a `STORAGE_TIPO=disco`. Las rutas `s3://` solo se leen con el almacén S3 configurado.

## Pruebas

- Unitarias: `AlmacenS3Test`, `FileStorageServiceTest`, `ComprobacionAlmacenTest` y `MigracionAlmacenServiceTest`.
- Contra un servidor S3 de verdad, solo si se indica: `AlmacenS3ServidorIT`, por ejemplo con S3Mock en local.

```bash
docker run -d --name tecozam-s3-dev -p 9090:9090 -e COM_ADOBE_TESTING_S3MOCK_STORE_INITIAL_BUCKETS=tecozam-fotos adobe/s3mock
S3_TEST_ENDPOINT=http://localhost:9090 S3_TEST_BUCKET=tecozam-fotos ./mvnw test -Dtest=AlmacenS3ServidorIT
```
