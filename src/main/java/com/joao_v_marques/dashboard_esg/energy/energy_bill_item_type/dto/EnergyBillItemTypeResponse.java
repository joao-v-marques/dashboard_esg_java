package com.joao_v_marques.dashboard_esg.energy.energy_bill_item_type.dto;

public record EnergyBillItemTypeResponse(
        Integer id,
        String name,
        String code,
        String category,
        boolean countsInTotal,
        boolean isActive
) {
}
