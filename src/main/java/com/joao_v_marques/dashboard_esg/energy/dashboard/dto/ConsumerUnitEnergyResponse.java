package com.joao_v_marques.dashboard_esg.energy.dashboard.dto;

import java.math.BigDecimal;

// Resumo do ano por UC (só as UCs com fatura no ano)
public record ConsumerUnitEnergyResponse(
        Integer consumerUnitId,
        String consumerUnitName,
        String unitName,
        int billCount,
        BigDecimal consumedKwh,
        BigDecimal injectedKwh,
        BigDecimal compensatedKwh,
        BigDecimal renewableCompensatedKwh,
        BigDecimal renewablePercentage,
        BigDecimal totalAmount
) {
}
