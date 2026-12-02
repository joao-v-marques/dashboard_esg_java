package com.joao_v_marques.dashboard_esg.energy.energy_source_type.dto;

public record EnergySourceTypeResponse(
        Integer id,
        String name,
        String code,
        boolean isRenewable,
        boolean isActive
) {
}
