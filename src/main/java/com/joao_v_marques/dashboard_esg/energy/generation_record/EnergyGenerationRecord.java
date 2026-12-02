package com.joao_v_marques.dashboard_esg.energy.generation_record;

import com.joao_v_marques.dashboard_esg.energy.generation_plant.EnergyGenerationPlant;
import com.joao_v_marques.dashboard_esg.users.user.User;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;

// Geração bruta da usina (leitura do inversor). Opcional: sem registro, o dashboard usa o injected_kwh da fatura
@Entity
@Table(name = "energy_generation_records")
@Getter
@Setter
@NoArgsConstructor
public class EnergyGenerationRecord {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "generation_plant_id", nullable = false)
    private EnergyGenerationPlant generationPlant;

    // Competência, sempre no dia 1 do mês (normalizada no service)
    @Column(name = "reference_month", nullable = false)
    private LocalDate referenceMonth;

    // Geração total, incluindo o autoconsumo que não passa pelo medidor
    @Column(name = "gross_generation_kwh", nullable = false)
    private BigDecimal grossGenerationKwh;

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
