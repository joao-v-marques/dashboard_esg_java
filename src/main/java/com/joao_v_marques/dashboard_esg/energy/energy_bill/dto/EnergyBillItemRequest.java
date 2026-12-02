package com.joao_v_marques.dashboard_esg.energy.energy_bill.dto;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

public record EnergyBillItemRequest(
        @NotNull(message = "Informe o tipo do item.")
        @Positive(message = "Informe um tipo de item válido.")
        Integer itemTypeId,

        // Obrigatória nos itens de compensação (validado no service)
        @Positive(message = "Informe uma usina válida.")
        Integer generationPlantId,

        @Size(max = 255, message = "A descrição do item deve conter no máximo 255 caracteres.")
        String description,

        @PositiveOrZero(message = "Os kWh do item não podem ser negativos.")
        @Digits(integer = 9, fraction = 3, message = "Os kWh do item devem conter no máximo 9 dígitos inteiros e 3 casas decimais.")
        BigDecimal kwh,

        @Digits(integer = 6, fraction = 8, message = "A tarifa deve conter no máximo 6 dígitos inteiros e 8 casas decimais.")
        BigDecimal unitPrice,

        // Negativo nas compensações
        @NotNull(message = "Informe o valor do item.")
        @Digits(integer = 10, fraction = 2, message = "O valor do item deve conter no máximo 10 dígitos inteiros e 2 casas decimais.")
        BigDecimal amount
) {
}
