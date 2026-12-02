package com.joao_v_marques.dashboard_esg.energy.credit_allocation;

import com.joao_v_marques.dashboard_esg.energy.consumer_unit.EnergyConsumerUnit;
import com.joao_v_marques.dashboard_esg.energy.generation_plant.EnergyGenerationPlant;
import com.joao_v_marques.dashboard_esg.users.user.User;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;

@Entity
@Table(name = "energy_credit_allocations")
@Getter
@Setter
@NoArgsConstructor
public class EnergyCreditAllocation {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "generation_plant_id", nullable = false)
    private EnergyGenerationPlant generationPlant;

    // UC que recebe os créditos da usina
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "beneficiary_consumer_unit_id", nullable = false)
    private EnergyConsumerUnit beneficiaryConsumerUnit;

    @Column(name = "percentage", nullable = false)
    private BigDecimal percentage;

    @Column(name = "valid_from", nullable = false)
    private LocalDate validFrom;

    // NULL = vigente. Um rateio novo encerra o anterior aqui em vez de alterá-lo
    @Column(name = "valid_until")
    private LocalDate validUntil;

    @Column(name = "notes")
    private String notes;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "inserted_by", nullable = false)
    private User insertedBy;

    @Column(name = "created_at")
    private OffsetDateTime createdAt = OffsetDateTime.now();

    @Column(name = "updated_at")
    private OffsetDateTime updatedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "updated_by")
    private User updatedBy;
}
