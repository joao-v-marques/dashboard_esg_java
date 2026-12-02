package com.joao_v_marques.dashboard_esg.energy.generation_plant.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

public record EnergyGenerationPlantResponse(
        Integer id,
        String name,
        String code,
        Integer consumerUnitId,
        String consumerUnitName,
        Integer sourceTypeId,
        String sourceTypeName,
        boolean isRenewable,
        BigDecimal installedCapacityKwp,
        LocalDate commissioningDate,
        boolean isActive
) {
}
