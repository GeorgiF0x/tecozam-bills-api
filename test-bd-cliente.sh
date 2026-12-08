#!/bin/sh
# Pasa toda la suite contra una BD creada desde cero por las migraciones Flyway,
# igual que la del cliente. La BD de desarrollo la genera Hibernate y no tiene
# las CHECK, longitudes ni indices de las migraciones: errores reales como el 500
# al dar de alta una matricula (CHECK de V3) solo aparecen aqui.
#
# Uso:  ./test-bd-cliente.sh                 (suite completa)
#       ./test-bd-cliente.sh -Dtest=AlgunIT  (lo que haya detras se pasa a Maven)
#
# Requiere el SQL Server local en Docker (contenedor tecozam-mssql-dev, ver
# README). La BD (tecozam_cliente_test, o la de MSSQL_BD) se borra y se vuelve a
# crear en cada uso; con MSSQL_BD distintas se pueden lanzar dos suites a la vez.
set -e
cd "$(dirname "$0")"

CONTENEDOR=${MSSQL_CONTENEDOR:-tecozam-mssql-dev}
PASSWORD=${MSSQL_SA_PASSWORD:-DevTest_2026!}
BD=${MSSQL_BD:-tecozam_cliente_test}

echo "== Recreando $BD en $CONTENEDOR"
MSYS_NO_PATHCONV=1 docker exec "$CONTENEDOR" /opt/mssql-tools18/bin/sqlcmd -S localhost -U sa -P "$PASSWORD" -C -b -Q "
IF DB_ID('$BD') IS NOT NULL BEGIN ALTER DATABASE [$BD] SET SINGLE_USER WITH ROLLBACK IMMEDIATE; DROP DATABASE [$BD]; END;
CREATE DATABASE [$BD];"

echo "== Suite contra $BD (Flyway construye el esquema al arrancar el primer test)"
./mvnw test \
  "-Dspring.datasource.url=jdbc:sqlserver://localhost:1433;databaseName=$BD;encrypt=true;trustServerCertificate=true" \
  "-Dspring.datasource.password=$PASSWORD" \
  -Dspring.flyway.enabled=true \
  "$@"
