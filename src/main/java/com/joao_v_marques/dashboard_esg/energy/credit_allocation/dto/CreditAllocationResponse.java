package com.joao_v_marques.dashboard_esg.energy.credit_allocation.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;

public record CreditAllocationResponse(
        Integer id,
        Integer generationPlantId,
        Integer beneficiaryConsumerUnitId,
        String beneficiaryConsumerUnitName,
        BigDecimal percentage,
        LocalDate validFrom,
        LocalDate validUntil,
        boolean isCurrent,
        String notes,
        String insertedByName,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt,
        String updatedByName
) {
}
