package com.joao_v_marques.dashboard_esg.energy.energy_bill;

import com.joao_v_marques.dashboard_esg.energy.energy_bill_item_type.EnergyBillItemType;
import com.joao_v_marques.dashboard_esg.energy.generation_plant.EnergyGenerationPlant;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

// Linha da fatura. Não tem controller próprio: os itens entram e saem junto com a fatura
@Entity
@Table(name = "energy_bill_items")
@Getter
@Setter
@NoArgsConstructor
public class EnergyBillItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "bill_id", nullable = false)
    private EnergyBill bill;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "item_type_id", nullable = false)
    private EnergyBillItemType itemType;

    // Origem dos créditos: obrigatória nos itens de compensação e nula nos demais
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "generation_plant_id")
    private EnergyGenerationPlant generationPlant;

    // Texto como aparece na fatura
    @Column(name = "description")
    private String description;

    // NULL em encargos sem energia
    @Column(name = "kwh")
    private BigDecimal kwh;

    // Tarifa como aparece na fatura (R$/kWh); só faz sentido com kWh
    @Column(name = "unit_price")
    private BigDecimal unitPrice;

    // Valor em R$, negativo nas compensações
    @Column(name = "amount", nullable = false)
    private BigDecimal amount;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt = OffsetDateTime.now();
}
