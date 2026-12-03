package com.tecozam.bills.factura.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import com.tecozam.bills.shared.domain.Textos;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.PrePersist;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;
import java.time.LocalDate;

@Entity
@Table(name = "factura_documentos")
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class FacturaDocumento {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "factura_id", nullable = false)
    private Factura factura;

    @Column(name = "pais")
    private String pais;

    @Column(name = "num_documento")
    private String numDocumento;

    @Column(name = "fecha_documento")
    private LocalDate fechaDocumento;

    @Column(name = "importe", precision = 12, scale = 2)
    private BigDecimal importe;

    // Textos de OCR/IA/lector: longitudes de la BD del cliente (Flyway), ver Textos
    @PrePersist
    @PreUpdate
    private void recortarTextos() {
        pais = Textos.recortar(pais, 50);
        numDocumento = Textos.recortar(numDocumento, 100);
    }
}
