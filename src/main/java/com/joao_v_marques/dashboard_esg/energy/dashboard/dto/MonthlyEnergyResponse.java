package com.joao_v_marques.dashboard_esg.energy.dashboard.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record MonthlyEnergyResponse(
        LocalDate referenceMonth,
        int billCount,
        BigDecimal consumedKwh,
        // Soma só das usinas com geração conhecida no mês (ver PlantGenerationResponse)
        BigDecimal generatedKwh,
        BigDecimal compensatedKwh,
        BigDecimal renewableCompensatedKwh,
        BigDecimal renewablePercentage,
        BigDecimal totalAmount,
        // Valor abatido da conta pelas compensações (R$, positivo)
        BigDecimal compensatedAmount,
        List<PlantGenerationResponse> plants
) {
}
