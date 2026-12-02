package com.joao_v_marques.dashboard_esg.energy.energy_bill_item_type.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record EnergyBillItemTypeRequest(
        @NotBlank(message = "Preencha o nome do tipo de item.")
        @Size(max = 100, message = "O nome do tipo de item deve conter no máximo 100 caracteres.")
        String name,

        @NotBlank(message = "Preencha o código do tipo de item.")
        @Size(max = 30, message = "O código do tipo de item deve conter no máximo 30 caracteres.")
        String code,

        // Define como o item entra nos indicadores (comentário da tabela energy_bill_item_types na V6)
        @NotBlank(message = "Informe a categoria do tipo de item.")
        @Pattern(regexp = "CONSUMPTION|COMPENSATION|ADJUSTMENT|CHARGE", message = "Informe uma categoria válida.")
        String category,

        @NotNull(message = "Informe se o item soma no valor a pagar.")
        Boolean countsInTotal
) {
}
