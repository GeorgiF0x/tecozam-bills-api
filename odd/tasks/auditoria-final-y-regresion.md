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

- [ ] T1 (S1): 4 revisiones en paralelo, solo lectura: cotejo/facturas, resto del backend, web y PWA. Ruta: delegada (Mapping trigger: unos 480 ficheros, fuera del presupuesto inline).
- [ ] T2 (S1): verificar cada hallazgo y corregir los confirmados, con test RED→GREEN. Ruta: inline, salvo que el Writer trigger aplique.
- [ ] T3 (S2): comando para pasar la suite contra una BD Flyway creada desde cero. Ruta: inline.
- [ ] T4 (S2): batería E2E de flujos críticos y arreglo de las 2 specs rotas (`prestamo-alerta` y credenciales de operario). Ruta: inline.
- [ ] T5 (S3): versión, guía y entrega. Ruta: inline.

## Log

- **L1 (2026-12-08):** «no me han mandado mas detalle pero quiero que revises la app a fondo de arriba abajo a ver si tiene fallos asiquer evisa , prepara test a pdoer ser reutilizables por si luego aparec otro error y vamos a terminar de una vez cone sta app a ver si la cobramos ya»
- **L2:** contexto.
  - Se parte de la v1.0.23 en main: api 9a312c3, que incluye el descuento de Repsol.
  - Los frontends tienen la versión 1.0.23 sin subir: web 1d7437f, pwa 1c0749b.
  - Esta misma semana aparecieron fallos que la BD de desarrollo no mostraba: las CHECK y las longitudes de Flyway.
