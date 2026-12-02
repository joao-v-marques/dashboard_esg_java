package com.joao_v_marques.dashboard_esg.energy.consumer_unit.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public record EnergyConsumerUnitRequest(
        @NotNull(message = "Informe a unidade da UC.")
        @Positive(message = "Informe uma unidade válida.")
        Integer unitId,

        @NotBlank(message = "Preencha o nome da UC.")
        @Size(max = 150, message = "O nome da UC deve conter no máximo 150 caracteres.")
        String name,

        @Size(max = 30, message = "O nº da instalação deve conter no máximo 30 caracteres.")
        String installationNumber,

        @Size(max = 150, message = "O nome da distribuidora deve conter no máximo 150 caracteres.")
        String distributorName,

        @NotBlank(message = "Informe o tipo de ligação da UC.")
        @Pattern(regexp = "SINGLE_PHASE|TWO_PHASE|THREE_PHASE", message = "Informe um tipo de ligação válido.")
        String connectionType,

        @NotNull(message = "Informe a constante de multiplicação do medidor.")
        @DecimalMin(value = "0", inclusive = false, message = "A constante de multiplicação deve ser maior que zero.")
        @Digits(integer = 7, fraction = 3, message = "A constante de multiplicação deve conter no máximo 7 dígitos inteiros e 3 casas decimais.")
        BigDecimal meterMultiplier
) {
}
