package com.joao_v_marques.dashboard_esg.energy.consumer_unit.dto;

import java.math.BigDecimal;

public record EnergyConsumerUnitResponse(
        Integer id,
        Integer unitId,
        String unitName,
        String name,
        String installationNumber,
        String distributorName,
        String connectionType,
        BigDecimal meterMultiplier,
        boolean isActive
) {
}
