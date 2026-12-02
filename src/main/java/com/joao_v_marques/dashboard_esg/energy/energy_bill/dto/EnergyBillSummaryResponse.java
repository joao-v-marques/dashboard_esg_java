package com.joao_v_marques.dashboard_esg.energy.energy_bill.dto;

import com.joao_v_marques.dashboard_esg.shared.storage.dto.StoredFileResponse;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;

// Linha da lista de faturas (planilha do controle): leituras e totais, sem os itens (esses vêm no GET /{id}).
// compensatedKwh é a soma dos itens de compensação; as leituras também servem de sugestão para a próxima fatura da UC
public record EnergyBillSummaryResponse(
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
        BigDecimal compensatedKwh,
        BigDecimal creditBalanceKwh,
        BigDecimal totalAmount,
        StoredFileResponse file,
        String insertedByName,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt,
        String updatedByName
) {
}
