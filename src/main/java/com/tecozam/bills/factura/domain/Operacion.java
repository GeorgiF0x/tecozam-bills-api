package com.tecozam.bills.factura.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import com.tecozam.bills.shared.domain.Textos;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDateTime;

@Entity
@Table(name = "operaciones")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Operacion {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "tarjeta_resumen_id", nullable = false)
    private TarjetaResumen tarjetaResumen;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "factura_id", nullable = false)
    private Factura factura;

    @Column(name = "referencia", length = 500)
    private String referencia;

    @Column(name = "concepto_original", length = 500)
    private String conceptoOriginal;

    @Column(name = "concepto_unificado", length = 500)
    private String conceptoUnificado;

    @Column(name = "establecimiento", length = 500)
    private String establecimiento;

    @Column(name = "observaciones", length = 500)
    private String observaciones;

    @Column(name = "fecha_hora")
    private LocalDateTime fechaHora;

    @Column(name = "kms")
    private Integer kms;

    @Column(name = "cantidad", precision = 10, scale = 2)
    private BigDecimal cantidad;

    @Column(name = "precio_neto", precision = 8, scale = 3)
    private BigDecimal precioNeto;

    @Column(name = "precio_iva_inc", precision = 8, scale = 3)
    private BigDecimal precioIvaInc;

    @Column(name = "precio_unitario", precision = 8, scale = 3)
    private BigDecimal precioUnitario;

    @Column(name = "precio_aplicado", precision = 8, scale = 3)
    private BigDecimal precioAplicado;

    @Column(name = "importe", precision = 10, scale = 2)
    private BigDecimal importe;

    @Column(name = "importe_total", precision = 10, scale = 2)
    private BigDecimal importeTotal;

    @Column(name = "dto_porcentaje", precision = 5, scale = 2)
    private BigDecimal dtoPorcentaje;

    @Column(name = "dto_total", precision = 10, scale = 2)
    private BigDecimal dtoTotal;

    @Column(name = "bonificacion", precision = 10, scale = 2)
    private BigDecimal bonificacion;

    /**
     * Importe antes del descuento de flota: el que marca el surtidor y sale en
     * el ticket. La factura guarda el final y el descuento, con signo distinto
     * segun el proveedor (Moeve en negativo, Repsol en positivo: 0,14 €/L), asi
     * que es final + |descuento|; sirve tambien para facturas ya importadas.
     * Solo con importe final positivo: en una linea de promocion de Moeve el
     * descuento es todo el importe y daria 0. null si no hay descuento.
     */
    public BigDecimal importeAntesDeDescuento() {
        if (importeTotal != null && importeTotal.signum() > 0 && dtoTotal != null && dtoTotal.signum() != 0) {
            return importeTotal.add(dtoTotal.abs());
        }
        return null;
    }

    // Longitudes de la BD del cliente (Flyway), no las 500 de @Column
    @PrePersist
    @PreUpdate
    private void truncateFields() {
        referencia = Textos.recortar(referencia, 100);
        conceptoOriginal = Textos.recortar(conceptoOriginal, 200);
        conceptoUnificado = Textos.recortar(conceptoUnificado, 30);
        establecimiento = Textos.recortar(establecimiento, 200);
        observaciones = Textos.recortar(observaciones, 100);
    }
}
