package com.joao_v_marques.dashboard_esg.energy.generation_plant.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;

public record EnergyGenerationPlantRequest(
        @NotBlank(message = "Preencha o nome da usina.")
        @Size(max = 150, message = "O nome da usina deve conter no máximo 150 caracteres.")
        String name,

        @NotBlank(message = "Preencha o código da usina.")
        @Size(max = 20, message = "O código da usina deve conter no máximo 20 caracteres.")
        String code,

        @NotNull(message = "Informe a UC onde a usina está instalada.")
        @Positive(message = "Informe uma UC válida.")
        Integer consumerUnitId,

        @NotNull(message = "Informe a fonte de energia da usina.")
        @Positive(message = "Informe uma fonte de energia válida.")
        Integer sourceTypeId,

        @DecimalMin(value = "0", inclusive = false, message = "A potência instalada deve ser maior que zero.")
        @Digits(integer = 8, fraction = 2, message = "A potência instalada deve conter no máximo 8 dígitos inteiros e 2 casas decimais.")
        BigDecimal installedCapacityKwp,

        LocalDate commissioningDate
) {
}
