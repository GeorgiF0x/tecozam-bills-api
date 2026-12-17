# Revisión del cliente tras la v1.0.24

Objetivo: atender una por una las incidencias y peticiones que el cliente envía tras la v1.0.24. Antes de cambiar nada, cada una se reproduce; las de cotejo, además, se añaden como caso nuevo a la matriz de regresión.
Ramas: una por tarea en el repo que toque (api, web o PWA). Tests: JUnit e IT con `MSSQL_BD=<bd> ./test-bd-cliente.sh`; Playwright `tests-e2e`.

## Specs

(Cada envío del cliente entra aquí como S#, con su texto literal.)

- **S1. Fotos que no se ven.** WhatsApp del 16/12, 10:12: «Buenos días, ya tengo app actualiazada Web 1.0.24 · Servidor 1.0.24 pero tengo todavia tickets con incidencia» / «y no vemos las fotos».
- **S2. Tres tickets de octubre sin operación.** Usuario: «en estos tres no encuentra la operacion, son de octubre». Captura `IMG_DICIEMBRE/image.png`, los tres en INCIDENCIA «Operación no existe»:
  - 07/10/2026 15:20, Vallecas - Villaverde - Retail & Oil Atendid, 85,46 €, 45,00 L;
  - 20/10/2026 15:29, Vallecas - Villaverde - Retail & Oil Atendid, 81,73 €, 47,00 L;
  - 26/10/2026 18:26, MEGINO slVallecas - Villaverde - Retail & Oil Ate…, 70,30 €, 42,12 L.

  En la misma captura, el CAMPSA del 14/10, 77,68 € y 41,12 L, está COTEJADO.
- **S3. Tickets nuevos sin operación.** 10:23: «Ahora los tickets que subimos no encuentra la operacion» / «alomejor falta alguna actualizacion? si es asi dime y no subo hasta que me esté actualizado».
- **S4. Siguen tickets con incidencia.** 10:12: «tengo todavia tickets con incidencia» / 10:15: «dime cuando puedas porque queriamos ya que se empezara a utilizar la app».
- **S5. Histórico de tarifas de Cepsa.** 12:03: «este es el historico que exporta de todo el 2026 para precios cepsa» / «Buenos días, este es un excel que nos ha hecho chat gpt de las tarifas que hemos tenido de cepsa, que nos lo pedías … por ahora estas , aun hay alguna ams». Archivo: `C:/Users/Usuario/Downloads/historico-tarifas-cepsa.csv`, con 1925 filas y las columnas Desde, Hasta, Producto, Sin IVA, Con IVA y Origen. La primera tarifa es del 31/12/2025.
- **S6. Ordenar las facturas por su fecha.** Usuario: «Aqui en estas pestañas necesito que podamos colocar por fecha de factura». Captura `IMG_DICIEMBRE/image copy.png`: la lista de Facturas sale en orden de importación, así que en la página 6 de 6 hay facturas de marzo, junio y julio (importadas el 16/12) detrás de las de noviembre.
  - Supuesto: por defecto, las más recientes por fecha de factura primero, con un selector «Ordenar» para elegir las más antiguas primero o el orden de importación.
- **S7. Buscar usuarios por nombre.** Usuario: «y en usuarios buscar por nombre por si tenemos que buscar a alguien». Captura `IMG_DICIEMBRE/image copy 2.png`: lista de operarios (119), con las columnas Usuario, Nombre, Teléfono, Estado y Creado, y sin buscador.
  - Buscador en las dos pestañas (Oficina y Campo), sin distinguir tildes ni mayúsculas, por usuario y nombre (y por email en Oficina).

- **S8. Fichero de errores de Diego.** Usuario: «esto es lo que venia … en el fichero que me amndo diego en la ultima entrega , no la de ahora». Fichero `errores-antes-v1.0.24.txt`, con un solo error:
  - «2026-12-11T10:00:26.894Z ERROR … Error no controlado en /api/operaciones: ServletOutputStream failed to write: java.io.IOException: Connection reset by peer» (`AsyncRequestNotUsableException`).

- **S9. Ver la foto desde la lista de tickets.** Usuario: «en la lista de tikets le ponemos un icono de imagen o ojo para que vean la foto del tiket , desde ahi ademas de dejarla en el modal del detalle?».
  - Un icono de imagen («Ver foto») en las acciones de cada fila con foto. Abre una ventana solo con las fotos, más grandes, y el detalle sigue igual.

## Tasks

| ID | Spec | Tipo | Estado | Ruta | Commit |
|---|---|---|---|---|---|
| T1 | S1 | probable despliegue | mensaje a Diego y a la oficina listo (`scratchpad/mensaje-diego-fotos.txt`); el backend ya avisa al arrancar si faltan fotos (`almacen-archivos-s3.md`) | — | api 11556d7 |
| T2 | S2 | duda o datos | esperando la tarjeta y la búsqueda en Operaciones | — | — |
| T3 | S3 | duda | respondida: es lo esperado | — | — |
| T4 | S4 | duda | preguntar si pulsaron «Re-cotejar» y cuáles quedan | — | — |
| T5 | S5 | mejora | recibido; analizar y proponer | — | — |
| T6 | S6 | mejora pedida | en la demo; al cliente, con «Sync fork» de la web | inline (web) | web 8be37a5 |
| T7 | S7 | mejora pedida | en la demo; al cliente, con «Sync fork» de la web | inline (web) | web 8be37a5 |
| T8 | S8 | mejora aprobada | en main y en la demo; al cliente, en la próxima actualización del backend | inline (api) | api 83a46d4 |
| T9 | S9 | mejora pedida | en la demo; al cliente, con «Sync fork» de la web | inline (web) | web 567f3a5 |

Tipos: bug, duda (se responde sin cambiar código), mejora (necesita el visto bueno del usuario) o datos (se arregla en su base de datos, no en el código).

## Log

- **L1 (2026-12-17):** petición del usuario: «vale hacemos una lista de tareas , te voy enviando lo que me han enviado para corregir o revisar».
- **L2 (2026-12-17):** primer envío (S1–S5), del WhatsApp del 16/12. Diagnóstico inicial, sin acceso a su servidor:
  - **S1:** ni la api ni la web cambiaron nada de fotos entre la v1.0.23 y la v1.0.24 (`git log` desde el 09/12). El e2e «detalle de un ticket con foto: la foto se ve» pasó contra la demo con la v1.0.24. Lo más probable es el paso 5 de la guía: la copia de `uploads-backup-v1.0.24` al volumen. También podría ser un `STORAGE_PATH` distinto. Se pregunta a la oficina si no se ve ninguna foto o solo las antiguas, y a Diego por el contenido de `/app/uploads`, la copia y los volúmenes.
  - **S3:** la operación aparece al importar la factura del proveedor. Al importarla, `FacturaService` lanza `cotejarPendientes` y los OPERACION_NO_EXISTE se reintentan solos. No falta ninguna actualización.
  - **S2:** con la v1.0.24, el respaldo por litros (±0,02 L y ±2 h) tampoco encuentra operación. O no está importada la factura de esa tarjeta, o se pagó de otra forma. Se piden la tarjeta y una búsqueda en Operaciones.
  - Mensajes para la oficina y para Diego: `scratchpad/respuesta-16-12.txt`.
- **L3 (2026-12-17):** S6 y S7, pedidas por el cliente a través del usuario. Las dos son solo web:
  - el listado de facturas viene entero del backend (`GET /facturas`) y `DataTable` pagina en el navegador;
  - `DataTable` ya tiene buscador (`searchable` y `searchText`), pero Usuarios no lo usa.
  - Las facturas de octubre de Moeve no aparecen importadas: las Moeve importadas el 16/12 son de marzo, junio y julio. Puede explicar S2 (los tickets de Vallecas de octubre).
- **L4 (2026-12-17):** T6 y T7 hechas en la rama web `feat/revision-cliente-orden-busqueda` (8be37a5).
  - RED: `regresion/web/revision-cliente.spec.ts` da 3 fallos; las facturas salían en orden de importación (noviembre, marzo, julio) y no había buscador.
  - GREEN: 3/3, y `regresion-web` completo 62/62 en local, con tsc limpio. El único error de lint de Usuarios (`set-state-in-effect`, línea 158) ya estaba antes.
  - El test del recorrido web que importa una factura la busca con el buscador, así que no depende del orden.
- **L5 (2026-12-17):** RDD de T6 y T7, con consentimiento («Revisar este cambio»). review-25cbe4113e2b7bec, con las lentes de legibilidad y fiabilidad, queda aprobada y reconocida. Deja una sugerencia informativa en `usuarios/page.tsx:69-71`.
- **L6 (2026-12-17):** el usuario contestó «Sí, súbelo a la demo». La web 8be37a5 está en main y en la demo. Contra la demo, `regresion-web` y `recorrido-web` dan 125 en verde y 1 omitida. Para el cliente solo hace falta el «Sync fork» de la web, sin tocar el backend.
- **L7 (2026-12-17):** S8. El fichero sale del paso 3 de la guía de la v1.0.24: recoge los errores del contenedor anterior, la v1.0.23, antes de actualizar. Tiene un solo error, del 11/12.
  - «Connection reset by peer» significa que el navegador cerró la conexión mientras el servidor enviaba la lista de operaciones: se cambió de página, se recargó o se cayó la red. Es una consulta, así que no se pierde nada.
  - En la v1.0.22 salió lo mismo en `/api/facturas`.
  - Mejora opcional, pendiente del visto bueno del usuario: que `GlobalExceptionHandler` lo registre como aviso y no como «Error no controlado».
- **L8 (2026-12-17):** el usuario aprueba la mejora de S8 («vale»).
  - `GlobalExceptionHandler.handleGeneric` registra `AsyncRequestNotUsableException` y `ClientAbortException` como aviso, sin traza ni respuesta (`return null`, como hace Spring en `ResponseEntityExceptionHandler`).
  - RED: 2 fallos en `GlobalExceptionHandlerTest`; acababan en 500 con «Error no controlado».
  - GREEN: 4/4.
  - El commit 83a46d4 se hizo antes de tener la suite completa: la primera pasada no llegó a ejecutarse porque Docker Desktop no estaba arrancado tras reiniciar el equipo. Se repite.
  - Suite completa con Docker arrancado: 767/767.
- **L9 (2026-12-17):** RDD de T8 con consentimiento («Revisar este cambio»).
  - review-a54e96951fcebbba, con las lentes de resiliencia y legibilidad, queda aprobada y reconocida.
  - Avisos informativos:
    - el `return null` del manejador es lo que hace Spring con esta excepción: `HttpEntityMethodProcessor` da la petición por atendida sin escribir respuesta;
    - una sugerencia sobre los tests.
  - Subido a main (83a46d4 y la documentación).
- **L10 (2026-12-17):** T9 hecha.
  - Icono «Ver foto» (`ImageIcon`) en las filas con foto. Abre `FotosDialog`, que reutiliza `FotoTicket` en tamaño grande.
  - RED: 1 fallo, porque no había botón. GREEN: `revision-cliente.spec.ts` 4/4 y `regresion-web` 63/63 en local.
  - RDD review-35fc7ff9841f49ca, aprobada y reconocida. Su aviso: el `imagenUrl` antiguo se pinta sin token, igual que en el detalle actual.
  - Subido a main (web 567f3a5). Contra la demo, `regresion-web` y `recorrido-web` dan 126 en verde y 1 omitida.
- **L11 (2026-12-17):** a raíz de T1, el usuario pidió la opción 1 (carpeta permanente) y dejar S3 preparado. Feature `odd/tasks/almacen-archivos-s3.md`: comprobación del almacén al arrancar, S3 o R2 apagado por defecto y migración de disco a S3. Verificada, con RDD aprobada y subida a main (9526c8d).
- **L12 (2026-12-17):** el usuario pide no depender de las respuestas: «has mirado en nue4stro servidor de pruebas si funcioan todo bien con playwringth= y la abteria de pruebas? hay que amplñiarla?».
  - **Hueco detectado:** ninguna prueba detectaba la pérdida de fotos en un despliegue. Todas borran sus tickets al acabar, y en la demo no quedaba ninguno con foto.
  - **Batería ampliada** (web, rama `test/bateria-ampliada`, 3853de8):
    - `regresion/api/testigo-fotos.spec.ts`, con un ticket permanente «TESTIGO FOTOS (no borrar)» cuya foto tiene que verse siempre;
    - en `recorrido/web/flujos.spec.ts`, «Ver foto» desde la lista con el backend real, el buscador de Usuarios con tilde y el orden de Facturas en los dos sentidos.
  - **Contra la demo,** las 5 baterías dan 204 en verde y 5 omitidas.
  - **Prueba del despliegue:**
    - el push de dos commits de documentación provoca un redespliegue de Dokploy, con 502 entre los 12 y los 15 s; es inmediato porque el `Dockerfile` solo copia `pom.xml` y `src`, y la imagen sale de la caché;
    - después, la foto del testigo se sigue viendo a los 35 s y otra vez a las 22:43.
    - Conclusión: la demo conserva las fotos entre despliegues. Lo del cliente viene de su procedimiento manual con `docker rm` y la copia, no del código.

