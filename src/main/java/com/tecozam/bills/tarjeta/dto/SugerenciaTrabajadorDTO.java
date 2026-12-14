package com.tecozam.bills.tarjeta.dto;

/**
 * Trabajador que probablemente lleva una tarjeta creada al importar una factura
 * y, si tiene una sola, su tarjeta activa del mismo proveedor (la que quiza
 * sustituye la nueva).
 */
public record SugerenciaTrabajadorDTO(
        Long trabajadorId,
        String nombre,
        String motivo,
        Long tarjetaAnteriorId,
        String tarjetaAnteriorNumero
) {}
