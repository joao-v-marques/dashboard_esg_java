package com.joao_v_marques.dashboard_esg.energy.energy_source_type;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.OffsetDateTime;

@Entity
@Table(name = "energy_source_types")
@Getter
@Setter
@NoArgsConstructor
public class EnergySourceType {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @Column(name = "name", nullable = false, unique = true)
    private String name;

    @Column(name = "code", nullable = false, unique = true)
    private String code;

    // Define se os créditos das usinas desta fonte entram no % renovável do dashboard
    @Column(name = "is_renewable", nullable = false)
    private boolean isRenewable;

    @Column(name = "is_active", nullable = false)
    private boolean isActive = true;

    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt = OffsetDateTime.now();
}
