package com.joao_v_marques.dashboard_esg.energy.dashboard.dto;

import java.util.List;

// Resposta única do dashboard de energia: todos os indicadores do mesmo ano-base numa chamada só
public record EnergyDashboardResponse(
        int year,
        // Anos que têm fatura lançada, para o select de ano-base
        List<Integer> availableYears,
        EnergyTotalsResponse totals,
        // Sempre 12 meses (janeiro a dezembro), zerados quando não há fatura
        List<MonthlyEnergyResponse> months,
        List<ConsumerUnitEnergyResponse> consumerUnits
) {
}
