package com.tecozam.bills.shared.domain;

/**
 * Recorte de textos que vienen de fuera (OCR, IA, lectores de factura) a la
 * longitud de su columna. Las longitudes son las de la BD creada por Flyway
 * (la del cliente), mas cortas que las que genera Hibernate en desarrollo: un
 * texto mas largo daba 500 «String or binary data would be truncated».
 */
public final class Textos {

    private Textos() {
    }

    public static String recortar(String texto, int max) {
        return texto != null && texto.length() > max ? texto.substring(0, max) : texto;
    }
}
