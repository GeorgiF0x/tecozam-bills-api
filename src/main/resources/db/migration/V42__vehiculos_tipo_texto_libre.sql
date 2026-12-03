-- =============================================================================
-- V42__vehiculos_tipo_texto_libre.sql
--
-- CK_vehiculos_tipo (V3) solo admite TURISMO/FURGONETA/CAMION/MAQUINARIA, pero
-- la aplicacion ya guarda vehiculos.tipo como texto libre: el alta desde la
-- PWA (POST /vehiculos/mios) usa "Sin clasificar" y la importacion de Excel o
-- PDF copia lo que trae la columna Tipo. En una BD creada por Flyway (la del
-- cliente) el INSERT falla con un 500 ("No nos deja subir una matricula
-- nueva", 03/12/2026). En dev no se ve porque Hibernate crea el esquema sin
-- esa CHECK.
--
-- Se busca por columna, no por nombre, por si la constraint se llama distinto.
-- Sintaxis plana sin BEGIN/END/GO (ver V20/V23: ese patron fallo en silencio).
-- =============================================================================

DECLARE @ck_name NVARCHAR(255);

SELECT @ck_name = cc.name
FROM sys.check_constraints cc
JOIN sys.columns c
    ON c.object_id = cc.parent_object_id
   AND c.column_id = cc.parent_column_id
WHERE cc.parent_object_id = OBJECT_ID('dbo.vehiculos')
  AND c.name = 'tipo';

IF @ck_name IS NOT NULL
    EXEC ('ALTER TABLE [dbo].[vehiculos] DROP CONSTRAINT [' + @ck_name + ']');
