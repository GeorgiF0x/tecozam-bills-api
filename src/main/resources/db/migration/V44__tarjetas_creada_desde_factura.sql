-- =============================================================================
-- V44__tarjetas_creada_desde_factura.sql
-- Tecozam Bills Manager - Aviso de tarjetas nuevas creadas al importar una
-- factura (v1.0.24)
--
-- Al importar una factura, FacturaService da de alta sola cualquier tarjeta que
-- no este en el maestro. Caso real (10/12/2026): Repsol cambio la tarjeta de un
-- operario (3606 -> 4141), la nueva se creo sin avisar a nadie y sin asignar, el
-- operario no podia elegirla en la App y su ticket quedo en «Operacion no existe».
--
-- creada_desde_factura: la web avisa hasta que alguien la revisa o la asigna.
-- alias_factura / conductor_factura: lo que trae su bloque en la factura, para
-- sugerir el trabajador. Mismas longitudes que tarjeta_resumenes (V4).
--
-- Las tarjetas existentes quedan con creada_desde_factura = 0 (sin aviso).
-- Sintaxis plana idempotente (sin BEGIN/END/GO), mismo patron seguro que
-- V23/V34/V35/V37/V38/V39/V40.
-- =============================================================================

IF COL_LENGTH('dbo.tarjetas', 'creada_desde_factura') IS NULL
    ALTER TABLE [dbo].[tarjetas] ADD [creada_desde_factura] BIT NOT NULL CONSTRAINT DF_tarjetas_creada_desde_factura DEFAULT 0;

IF COL_LENGTH('dbo.tarjetas', 'alias_factura') IS NULL
    ALTER TABLE [dbo].[tarjetas] ADD [alias_factura] VARCHAR(100) NULL;

IF COL_LENGTH('dbo.tarjetas', 'conductor_factura') IS NULL
    ALTER TABLE [dbo].[tarjetas] ADD [conductor_factura] VARCHAR(200) NULL;
