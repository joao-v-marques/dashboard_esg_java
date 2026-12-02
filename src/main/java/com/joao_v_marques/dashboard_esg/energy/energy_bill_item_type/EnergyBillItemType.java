package com.joao_v_marques.dashboard_esg.energy.energy_bill_item_type;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.OffsetDateTime;

@Entity
@Table(name = "energy_bill_item_types")
@Getter
@Setter
@NoArgsConstructor
public class EnergyBillItemType {

    // Categoria dos créditos de GD: exige usina no item e entra no kWh compensado/% renovável do dashboard
    public static final String COMPENSATION = "COMPENSATION";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "name", nullable = false, unique = true)
    private String name;

    @Column(name = "code", nullable = false, unique = true)
    private String code;

    // CONSUMPTION, COMPENSATION, ADJUSTMENT ou CHARGE (validado na DTO e pela ck_bill_item_type_category)
    @Column(name = "category", nullable = false, length = 20)
    private String category;

    // FALSE = item informativo, não soma no valor a pagar
    @Column(name = "counts_in_total", nullable = false)
    private boolean countsInTotal = true;

    @Column(name = "is_active", nullable = false)
    private boolean isActive = true;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt = OffsetDateTime.now();
}
