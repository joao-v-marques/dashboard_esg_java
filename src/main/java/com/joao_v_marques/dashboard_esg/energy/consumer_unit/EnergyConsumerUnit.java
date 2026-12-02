package com.joao_v_marques.dashboard_esg.energy.consumer_unit;

import com.joao_v_marques.dashboard_esg.shared.units.Unit;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

@Entity
@Table(name = "energy_consumer_units")
@Getter
@Setter
@NoArgsConstructor
public class EnergyConsumerUnit {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "unit_id", nullable = false)
    private Unit unit;

    @Column(name = "name", nullable = false, unique = true)
    private String name;

    // Nº da instalação/UC na fatura da distribuidora
    @Column(name = "installation_number", unique = true)
    private String installationNumber;

    @Column(name = "distributor_name")
    private String distributorName;

    // SINGLE_PHASE, TWO_PHASE ou THREE_PHASE: define o custo de disponibilidade
    @Column(name = "connection_type", nullable = false, length = 20)
    private String connectionType;

    // Constante atual do medidor: sugestão para a próxima fatura, atualizada pela fatura mais recente da UC
    @Column(name = "meter_multiplier", nullable = false)
    private BigDecimal meterMultiplier;

    @Column(name = "is_active", nullable = false)
    private boolean isActive = true;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt = OffsetDateTime.now();
}
