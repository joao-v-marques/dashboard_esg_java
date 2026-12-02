package com.joao_v_marques.dashboard_esg.energy.energy_bill;

import com.joao_v_marques.dashboard_esg.energy.consumer_unit.EnergyConsumerUnit;
import com.joao_v_marques.dashboard_esg.shared.storage.StoredFile;
import com.joao_v_marques.dashboard_esg.users.user.User;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;

@Entity
@Table(name = "energy_bills")
@Getter
@Setter
@NoArgsConstructor
public class EnergyBill {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Integer id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "consumer_unit_id", nullable = false)
    private EnergyConsumerUnit consumerUnit;

    // Competência, sempre no dia 1 do mês (normalizada no service)
    @Column(name = "reference_month", nullable = false)
    private LocalDate referenceMonth;

    @Column(name = "due_date")
    private LocalDate dueDate;

    // Medidor: kWh = (leitura atual - leitura anterior) x constante de multiplicação
    @Column(name = "meter_multiplier", nullable = false)
    private BigDecimal meterMultiplier;

    @Column(name = "consumption_previous_reading", nullable = false)
    private BigDecimal consumptionPreviousReading;

    @Column(name = "consumption_current_reading", nullable = false)
    private BigDecimal consumptionCurrentReading;

    // NULL quando a UC não tem usina em operação na competência
    @Column(name = "injection_previous_reading")
    private BigDecimal injectionPreviousReading;

    @Column(name = "injection_current_reading")
    private BigDecimal injectionCurrentReading;

    // Calculados a partir das leituras, ou informados à mão quando houve troca de medidor no mês
    @Column(name = "consumed_kwh", nullable = false)
    private BigDecimal consumedKwh;

    @Column(name = "injected_kwh")
    private BigDecimal injectedKwh;

    // Saldo de créditos informado na fatura pela distribuidora
    @Column(name = "credit_balance_kwh")
    private BigDecimal creditBalanceKwh;

    @Column(name = "total_amount", nullable = false)
    private BigDecimal totalAmount;

    // PDF da fatura, opcional
    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "file_id", unique = true)
    private StoredFile file;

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
