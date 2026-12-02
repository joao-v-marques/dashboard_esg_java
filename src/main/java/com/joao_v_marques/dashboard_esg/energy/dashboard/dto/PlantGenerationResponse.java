package com.joao_v_marques.dashboard_esg.energy.dashboard.dto;

import java.math.BigDecimal;

// Energia gerada pela usina no mês. generationSource diz de onde veio o número:
//   INVERTER = leitura do inversor (energy_generation_records)
//   BILL     = injected_kwh da fatura da UC (só quando a usina é a única da UC em operação no mês)
//   null     = sem dado no mês (generatedKwh também null)
public record PlantGenerationResponse(
        Integer plantId,
        String plantName,
        BigDecimal generatedKwh,
        String generationSource
) {
}
