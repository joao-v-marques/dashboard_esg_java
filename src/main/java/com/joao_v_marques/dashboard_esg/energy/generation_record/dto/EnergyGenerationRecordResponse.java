package com.joao_v_marques.dashboard_esg.energy.generation_record.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;

public record EnergyGenerationRecordResponse(
        Integer id,
        Integer generationPlantId,
        String generationPlantName,
        LocalDate referenceMonth,
        BigDecimal grossGenerationKwh,
        String notes,
        String insertedByName,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt,
        String updatedByName
) {
}
