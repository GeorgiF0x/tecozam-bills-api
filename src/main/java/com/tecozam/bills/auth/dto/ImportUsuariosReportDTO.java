package com.tecozam.bills.auth.dto;

import java.util.List;

public record ImportUsuariosReportDTO(
        int creados,
        int existentes,
        List<String> errores,
        long duracionMs,
        // Operarios creados con una ficha nueva habiendo fichas parecidas: el usuario se crea, pero hay que revisarlo.
        List<String> avisos
) {}
