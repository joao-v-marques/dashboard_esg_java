package com.joao_v_marques.dashboard_esg.energy.dashboard.dto;

import java.math.BigDecimal;

// Totais do ano. O % renovável é recalculado a partir das somas do ano, não é média dos meses
public record EnergyTotalsResponse(
        int billCount,
        BigDecimal consumedKwh,
        BigDecimal generatedKwh,
        BigDecimal compensatedKwh,
        BigDecimal renewableCompensatedKwh,
        BigDecimal renewablePercentage,
        BigDecimal totalAmount,
        // Valor abatido da conta pelas compensações (R$, positivo)
        BigDecimal compensatedAmount,
        // Soma do saldo de créditos da última fatura com saldo de cada UC no ano; null se nenhuma informou
        BigDecimal creditBalanceKwh
) {
}
