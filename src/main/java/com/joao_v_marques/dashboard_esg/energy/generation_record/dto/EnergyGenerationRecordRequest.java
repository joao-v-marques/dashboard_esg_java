package com.joao_v_marques.dashboard_esg.energy.generation_record.dto;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

import java.math.BigDecimal;
import java.time.LocalDate;

public record EnergyGenerationRecordRequest(
        @NotNull(message = "Informe a usina.")
        @Positive(message = "Informe uma usina válida.")
        Integer generationPlantId,

        // Qualquer dia do mês: o service normaliza para o dia 1
        @NotNull(message = "Informe a competência da leitura.")
        LocalDate referenceMonth,

        @NotNull(message = "Informe a geração bruta em kWh.")
        @PositiveOrZero(message = "A geração bruta não pode ser negativa.")
        @Digits(integer = 9, fraction = 3, message = "A geração bruta deve conter no máximo 9 dígitos inteiros e 3 casas decimais.")
        BigDecimal grossGenerationKwh,

        String notes
) {
}
