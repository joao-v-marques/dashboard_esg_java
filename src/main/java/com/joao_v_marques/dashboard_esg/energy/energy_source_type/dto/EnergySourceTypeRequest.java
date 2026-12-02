package com.joao_v_marques.dashboard_esg.energy.energy_source_type.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record EnergySourceTypeRequest(
        @NotBlank(message = "Preencha o nome da fonte de energia.")
        @Size(max = 100, message = "O nome da fonte de energia deve conter no máximo 100 caracteres.")
        String name,

        @NotBlank(message = "Preencha o código da fonte de energia.")
        @Size(max = 30, message = "O código da fonte de energia deve conter no máximo 30 caracteres.")
        String code,

        @NotNull(message = "Informe se a fonte de energia é renovável.")
        Boolean isRenewable
) {
}
