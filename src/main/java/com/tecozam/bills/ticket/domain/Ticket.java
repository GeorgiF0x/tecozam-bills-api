package com.tecozam.bills.ticket.domain;

import com.tecozam.bills.factura.domain.Operacion;
import com.tecozam.bills.proveedor.domain.Proveedor;
import com.tecozam.bills.shared.domain.BaseEntity;
import com.tecozam.bills.tarjeta.domain.Tarjeta;
import com.tecozam.bills.trabajador.domain.Trabajador;
import com.tecozam.bills.vehiculo.domain.Vehiculo;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import com.tecozam.bills.shared.domain.Textos;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.PrePersist;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.BatchSize;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "tickets")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
@EqualsAndHashCode(callSuper = true)
public class Ticket extends BaseEntity {

    @Column(nullable = false)
    private String origen;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "proveedor_id")
    private Proveedor proveedor;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "trabajador_id")
    private Trabajador trabajador;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "tarjeta_id")
    private Tarjeta tarjeta;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "vehiculo_id")
    private Vehiculo vehiculo;

    @Column(name = "estacion")
    private String estacion;

    @Column(name = "direccion")
    private String direccion;

    @Column(name = "num_tarjeta_4ultimos")
    private String numTarjeta4ultimos;

    @Column(name = "matricula")
    private String matricula;

    @Column(name = "producto")
    private String producto;

    @Column(name = "num_recibo")
    private String numRecibo;

    @Column(name = "nif_estacion")
    private String nifEstacion;

    @Column(name = "imagen_url")
    private String imagenUrl;

    @Column(name = "concepto")
    private String concepto;

    /**
     * COMBUSTIBLE o PEAJE — elegido por el operario al capturar (ver TipoGasto).
     * columnDefinition con DEFAULT: en dev, ddl-auto=update genera su propio
     * ALTER TABLE (sin pasar por la migracion V36), y sin default explicito
     * SQL Server lo rechaza en una tabla "tickets" no vacia.
     */
    @Column(name = "tipo_gasto", nullable = false, columnDefinition = "VARCHAR(20) DEFAULT 'COMBUSTIBLE'")
    @Builder.Default
    private String tipoGasto = "COMBUSTIBLE";

    @Column(name = "observaciones", columnDefinition = "NVARCHAR(MAX)")
    private String observaciones;

    @Column(name = "fecha_hora")
    private LocalDateTime fechaHora;

    @Column(name = "kms")
    private Integer kms;

    @Column(name = "litros", precision = 10, scale = 2)
    private BigDecimal litros;

    @Column(name = "precio_litro", precision = 8, scale = 3)
    private BigDecimal precioLitro;

    @Column(name = "importe_total", nullable = false, precision = 10, scale = 2)
    private BigDecimal importeTotal;

    @Column(name = "estado_cotejo", nullable = false)
    @Builder.Default
    private String estadoCotejo = "PENDIENTE";

    @ManyToOne(fetch = FetchType.LAZY, optional = true)
    @JoinColumn(name = "operacion_cotejada_id")
    private Operacion operacionCotejada;

    @Column(name = "tipo_incidencia", length = 50)
    private String tipoIncidencia;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "asignado_a_id")
    private com.tecozam.bills.auth.domain.Usuario asignadoA;

    @Column(name = "notas_resolucion", length = 500)
    private String notasResolucion;

    @Column(name = "resuelto_en")
    private LocalDateTime resueltoEn;

    /**
     * true si las lineas de este ticket (varias fotos) no cuadran entre si
     * (ver {@link com.tecozam.bills.ticket.application.TicketLineaPlausibilidadValidator}).
     * No bloquea la creacion, solo marca para revision humana — mismo patron
     * que {@link com.tecozam.bills.factura.domain.Factura#isRequiereRevisionManual()}.
     */
    @Column(name = "requiere_revision_manual", nullable = false)
    @Builder.Default
    private boolean requiereRevisionManual = false;

    /**
     * Lineas (una por foto) que componen este ticket cuando viene de una
     * captura multi-foto. Los campos escalares de arriba (estacion,
     * importeTotal, litros...) se mantienen por ahora para no romper el
     * flujo de 1-foto-1-ticket existente; T3 de
     * odd/tasks/ticket-multi-foto.md migra la creacion a usar solo esta
     * lista.
     */
    @OneToMany(mappedBy = "ticket", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("id") // «Línea N» de las incidencias del cotejo es la N-esima en este orden
    @BatchSize(size = 50) // el cotejo recorre las lineas de todos los tickets: sin esto, una consulta por ticket
    @Builder.Default
    private List<TicketLinea> lineas = new ArrayList<>();

    // Textos de OCR/IA/lector: longitudes de la BD del cliente (Flyway), ver Textos
    @PrePersist
    @PreUpdate
    private void recortarTextos() {
        estacion = Textos.recortar(estacion, 150);
        concepto = Textos.recortar(concepto, 150);
        producto = Textos.recortar(producto, 100);
        numRecibo = Textos.recortar(numRecibo, 50);
        direccion = Textos.recortar(direccion, 250);
        matricula = Textos.recortar(matricula, 20);
        nifEstacion = Textos.recortar(nifEstacion, 20);
    }
}
