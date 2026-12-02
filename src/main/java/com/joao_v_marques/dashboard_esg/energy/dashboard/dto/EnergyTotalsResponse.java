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
        BigDecimal totalAmount
) {
}
