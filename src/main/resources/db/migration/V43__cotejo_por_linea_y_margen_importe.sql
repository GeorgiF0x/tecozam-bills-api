-- =============================================================================
-- V43__cotejo_por_linea_y_margen_importe.sql
-- Tecozam Bills Manager - v1.0.24 (odd/tasks/v1024-cotejo-lineas-litros.md)
--
-- S5: cada linea del ticket se coteja con su propia operacion (las facturas
-- separan el repostaje en una operacion por producto: gasoleo + AdBlue).
-- ticket_lineas.operacion_cotejada_id guarda ese enlace; tickets.operacion_cotejada_id
-- sigue siendo el de la linea principal.
--
-- S1: margen de importe del cotejo, configurable por ADMIN (1-15 %). La fila
-- unica de configuracion_import (V26) recibe el 5 % de siempre.
--
-- tickets.tipo_incidencia no tiene CHECK (V8 la crea como VARCHAR(50) libre),
-- asi que el tipo nuevo TARJETA_DISTINTA no necesita cambios de esquema.
--
-- Sintaxis plana idempotente (sin BEGIN/END/GO), mismo patron seguro que
-- V34/V35/V37-V40: ese otro patron fallo en silencio en el servidor del cliente.
-- =============================================================================

IF COL_LENGTH('dbo.ticket_lineas', 'operacion_cotejada_id') IS NULL
    ALTER TABLE [dbo].[ticket_lineas] ADD [operacion_cotejada_id] BIGINT NULL;

IF OBJECT_ID('dbo.FK_ticket_lineas_operacion_cotejada', 'F') IS NULL
    ALTER TABLE [dbo].[ticket_lineas] ADD CONSTRAINT [FK_ticket_lineas_operacion_cotejada]
        FOREIGN KEY ([operacion_cotejada_id]) REFERENCES [dbo].[operaciones] ([id]) ON DELETE NO ACTION;

IF NOT EXISTS (
    SELECT 1 FROM sys.indexes
    WHERE name = 'IX_ticket_lineas_operacion_cotejada_id'
      AND object_id = OBJECT_ID('dbo.ticket_lineas')
)
    CREATE NONCLUSTERED INDEX [IX_ticket_lineas_operacion_cotejada_id]
        ON [dbo].[ticket_lineas] ([operacion_cotejada_id]);

IF COL_LENGTH('dbo.configuracion_import', 'margen_importe_pct') IS NULL
    ALTER TABLE [dbo].[configuracion_import] ADD [margen_importe_pct] INT NOT NULL
        CONSTRAINT DF_configuracion_import_margen_importe_pct DEFAULT 5;
