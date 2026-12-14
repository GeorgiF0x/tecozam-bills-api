package com.tecozam.bills.admin.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * Fila unica de configuracion global: si el modo LLM esta activo, el import
 * (listado de tarjetas y facturas/extracto) usa un LLM en vez de los parsers
 * deterministas; y el margen de importe del cotejo. No extiende BaseEntity: es
 * un ajuste de sistema, no un recurso de negocio con borrado logico.
 */
@Entity
@Table(name = "configuracion_import")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ConfiguracionImport {

    public static final int MARGEN_IMPORTE_PCT_DEFECTO = 5;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "modo_llm_activo", nullable = false)
    @Builder.Default
    private boolean modoLlmActivo = true;

    /**
     * Diferencia maxima, en %, entre el importe del ticket y el de su operacion
     * para darlos por buenos en el cotejo (v1.0.24, S1). Solo ADMIN lo cambia.
     * columnDefinition con DEFAULT por lo mismo que Ticket.tipoGasto: en dev,
     * ddl-auto=update hace su propio ALTER TABLE sobre una tabla con filas.
     */
    @Column(name = "margen_importe_pct", nullable = false, columnDefinition = "INT DEFAULT 5")
    @Builder.Default
    private int margenImportePct = MARGEN_IMPORTE_PCT_DEFECTO;

    @Column(name = "actualizado_en")
    private LocalDateTime actualizadoEn;

    @Column(name = "actualizado_por", length = 80)
    private String actualizadoPor;
}
