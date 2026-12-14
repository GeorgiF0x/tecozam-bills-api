package com.tecozam.bills.ticket.domain;

import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Familia de producto, para emparejar cada linea de un ticket con la operacion de
 * su producto (v1.0.24, S5): la factura separa el gasoleo y el AdBlue de un mismo
 * repostaje en dos operaciones.
 */
public enum FamiliaProducto {
    DIESEL, GASOLINA, ADBLUE, OTROS;

    private static final Pattern GASOLINA_95_98 = Pattern.compile("(?<!\\d)9[58](?!\\d)");

    /** Por el texto libre del producto (OCR del ticket o concepto de la factura); null si no se reconoce. */
    public static FamiliaProducto reconocer(String texto) {
        if (texto == null) {
            return null;
        }
        String t = Normalizer.normalize(texto, Normalizer.Form.NFD).replaceAll("\\p{M}", "").toUpperCase(Locale.ROOT);
        if (t.contains("BLUE")) {
            return ADBLUE; // ADBLUE, AD BLUE, ECO BLUE, ECOBLUE
        }
        if (t.contains("DIESEL") || t.contains("GASOLE") || t.contains("GASOIL")) {
            return DIESEL;
        }
        if (t.contains("GASOLINA") || t.contains("PLOMO") || t.contains("EFITEC") || GASOLINA_95_98.matcher(t).find()) {
            return GASOLINA;
        }
        return null;
    }

    /** Familia de una operacion por su conceptoUnificado: lo que no es combustible ni AdBlue es OTROS; null si no lo trae. */
    public static FamiliaProducto deConcepto(String conceptoUnificado) {
        if (conceptoUnificado == null) {
            return null;
        }
        FamiliaProducto familia = reconocer(conceptoUnificado);
        return familia != null ? familia : OTROS;
    }

    public boolean esCombustible() {
        return this == DIESEL || this == GASOLINA;
    }
}
