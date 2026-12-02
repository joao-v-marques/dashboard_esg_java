package com.joao_v_marques.dashboard_esg.energy.energy_bill.dto;

import com.joao_v_marques.dashboard_esg.shared.storage.dto.StoredFileResponse;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

// Fatura completa, com leituras e itens
public record EnergyBillResponse(
        Integer id,
        Integer consumerUnitId,
        String consumerUnitName,
        String unitName,
        LocalDate referenceMonth,
        LocalDate dueDate,
        BigDecimal meterMultiplier,
        BigDecimal consumptionPreviousReading,
        BigDecimal consumptionCurrentReading,
        BigDecimal injectionPreviousReading,
        BigDecimal injectionCurrentReading,
        BigDecimal consumedKwh,
        BigDecimal injectedKwh,
        BigDecimal creditBalanceKwh,
        BigDecimal totalAmount,
        StoredFileResponse file,
        String notes,
        List<EnergyBillItemResponse> items,
        String insertedByName,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt,
        String updatedByName
) {
}
