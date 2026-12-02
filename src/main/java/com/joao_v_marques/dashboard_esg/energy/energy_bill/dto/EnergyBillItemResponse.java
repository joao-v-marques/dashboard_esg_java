package com.joao_v_marques.dashboard_esg.energy.energy_bill.dto;

import java.math.BigDecimal;

public record EnergyBillItemResponse(
        Integer id,
        Integer itemTypeId,
        String itemTypeName,
        String category,
        boolean countsInTotal,
        Integer generationPlantId,
        String generationPlantName,
        String description,
        BigDecimal kwh,
        BigDecimal unitPrice,
        BigDecimal amount
) {
}
