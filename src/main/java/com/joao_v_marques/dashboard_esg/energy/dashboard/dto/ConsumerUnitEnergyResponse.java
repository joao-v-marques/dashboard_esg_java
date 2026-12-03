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
        BigDecimal totalAmount,
        // Valor abatido da conta pelas compensações (R$, positivo)
        BigDecimal compensatedAmount,
        // Saldo de créditos da última fatura da UC no ano que informou saldo; null se nenhuma informou
        BigDecimal creditBalanceKwh
) {
}
