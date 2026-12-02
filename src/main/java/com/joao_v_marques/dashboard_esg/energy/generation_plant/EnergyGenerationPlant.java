package com.joao_v_marques.dashboard_esg.energy.generation_plant;

import com.joao_v_marques.dashboard_esg.energy.consumer_unit.EnergyConsumerUnit;
import com.joao_v_marques.dashboard_esg.energy.energy_source_type.EnergySourceType;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;

@Entity
@Table(name = "energy_generation_plants")
@Getter
@Setter
@NoArgsConstructor
public class EnergyGenerationPlant {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "name", nullable = false, unique = true)
    private String name;

    @Column(name = "code", nullable = false, unique = true)
    private String code;

    // UC onde a usina está instalada (atrás do medidor onde injeta energia)
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "consumer_unit_id", nullable = false)
    private EnergyConsumerUnit consumerUnit;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "source_type_id", nullable = false)
    private EnergySourceType sourceType;

    @Column(name = "installed_capacity_kwp")
    private BigDecimal installedCapacityKwp;

    // Início da compensação: antes dela a fatura da UC não tem leitura de injeção desta usina
    @Column(name = "commissioning_date")
    private LocalDate commissioningDate;

    @Column(name = "is_active", nullable = false)
    private boolean isActive = true;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt = OffsetDateTime.now();

    // Em operação na competência: inaugurada até o último dia do mês (sem data, considera desde sempre)
    public boolean isOperatingIn(LocalDate referenceMonth) {
        return commissioningDate == null || !commissioningDate.isAfter(referenceMonth.plusMonths(1).minusDays(1));
    }
}
