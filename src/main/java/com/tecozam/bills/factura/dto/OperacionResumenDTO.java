package com.tecozam.bills.factura.dto;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Totales de las operaciones que cumplen los filtros del listado y su reparto por concepto,
 * proveedor y conductor, sumados en la BD (Gastos). Las claves van tal cual, null incluido:
 * la web les pone la etiqueta, como cuando sumaba las operaciones ella misma.
 */
public record OperacionResumenDTO(
        long operaciones,
        BigDecimal importeTotal,
        BigDecimal litros,
        List<Grupo> porConcepto,
        List<Grupo> porProveedor,
        List<Grupo> porConductor
) {

    public record Grupo(String clave, long operaciones, BigDecimal importe, BigDecimal litros) {
        Grupo mas(Grupo otro) {
            return new Grupo(clave, operaciones + otro.operaciones, importe.add(otro.importe), litros.add(otro.litros));
        }
    }

    /** Filas de {@code OperacionRepository.resumir}: concepto, proveedor, conductor, nº, Σimporte, Σlitros. */
    public static OperacionResumenDTO de(List<Object[]> filas) {
        Map<String, Grupo> conceptos = new LinkedHashMap<>();
        Map<String, Grupo> proveedores = new LinkedHashMap<>();
        Map<String, Grupo> conductores = new LinkedHashMap<>();
        Grupo total = new Grupo(null, 0, BigDecimal.ZERO, BigDecimal.ZERO);
        for (Object[] fila : filas) {
            long n = (Long) fila[3];
            // Un importe o unos litros nulos cuentan como 0, igual que en la web.
            BigDecimal importe = fila[4] != null ? (BigDecimal) fila[4] : BigDecimal.ZERO;
            BigDecimal litros = fila[5] != null ? (BigDecimal) fila[5] : BigDecimal.ZERO;
            total = total.mas(new Grupo(null, n, importe, litros));
            sumar(conceptos, fila[0], n, importe, litros);
            sumar(proveedores, fila[1], n, importe, litros);
            sumar(conductores, fila[2], n, importe, litros);
        }
        return new OperacionResumenDTO(total.operaciones(), total.importe(), total.litros(),
                new ArrayList<>(conceptos.values()), new ArrayList<>(proveedores.values()),
                new ArrayList<>(conductores.values()));
    }

    private static void sumar(Map<String, Grupo> grupos, Object clave, long n, BigDecimal importe, BigDecimal litros) {
        grupos.merge((String) clave, new Grupo((String) clave, n, importe, litros), Grupo::mas);
    }
}
