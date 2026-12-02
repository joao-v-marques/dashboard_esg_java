package com.joao_v_marques.dashboard_esg.energy.energy_bill.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

// Mesmo request no POST e no PUT (no PUT os itens informados substituem os anteriores)
public record EnergyBillRequest(
        @NotNull(message = "Informe a UC da fatura.")
        @Positive(message = "Informe uma UC válida.")
        Integer consumerUnitId,

        // Qualquer dia do mês: o service normaliza para o dia 1
        @NotNull(message = "Informe a competência da fatura.")
        LocalDate referenceMonth,

        LocalDate dueDate,

        @NotNull(message = "Informe a constante de multiplicação do medidor.")
        @DecimalMin(value = "0", inclusive = false, message = "A constante de multiplicação deve ser maior que zero.")
        @Digits(integer = 7, fraction = 3, message = "A constante de multiplicação deve conter no máximo 7 dígitos inteiros e 3 casas decimais.")
        BigDecimal meterMultiplier,

        @NotNull(message = "Informe a leitura anterior de consumo.")
        @PositiveOrZero(message = "A leitura anterior de consumo não pode ser negativa.")
        @Digits(integer = 9, fraction = 3, message = "A leitura deve conter no máximo 9 dígitos inteiros e 3 casas decimais.")
        BigDecimal consumptionPreviousReading,

        @NotNull(message = "Informe a leitura atual de consumo.")
        @PositiveOrZero(message = "A leitura atual de consumo não pode ser negativa.")
        @Digits(integer = 9, fraction = 3, message = "A leitura deve conter no máximo 9 dígitos inteiros e 3 casas decimais.")
        BigDecimal consumptionCurrentReading,

        // Leituras de injeção: obrigatórias se a UC tem usina em operação na competência, nulas se não (validado no service)
        @PositiveOrZero(message = "A leitura anterior de injeção não pode ser negativa.")
        @Digits(integer = 9, fraction = 3, message = "A leitura deve conter no máximo 9 dígitos inteiros e 3 casas decimais.")
        BigDecimal injectionPreviousReading,

        @PositiveOrZero(message = "A leitura atual de injeção não pode ser negativa.")
        @Digits(integer = 9, fraction = 3, message = "A leitura deve conter no máximo 9 dígitos inteiros e 3 casas decimais.")
        BigDecimal injectionCurrentReading,

        // Opcionais: vazios, são calculados pelas leituras; preenchidos, corrigem o cálculo (troca de medidor no mês)
        @PositiveOrZero(message = "O consumo em kWh não pode ser negativo.")
        @Digits(integer = 9, fraction = 3, message = "O consumo deve conter no máximo 9 dígitos inteiros e 3 casas decimais.")
        BigDecimal consumedKwh,

        @PositiveOrZero(message = "A injeção em kWh não pode ser negativa.")
        @Digits(integer = 9, fraction = 3, message = "A injeção deve conter no máximo 9 dígitos inteiros e 3 casas decimais.")
        BigDecimal injectedKwh,

        @PositiveOrZero(message = "O saldo de créditos não pode ser negativo.")
        @Digits(integer = 9, fraction = 3, message = "O saldo de créditos deve conter no máximo 9 dígitos inteiros e 3 casas decimais.")
        BigDecimal creditBalanceKwh,

        @NotNull(message = "Informe o valor total da fatura.")
        @Digits(integer = 10, fraction = 2, message = "O valor total deve conter no máximo 10 dígitos inteiros e 2 casas decimais.")
        BigDecimal totalAmount,

        String notes,

        @NotEmpty(message = "Informe ao menos um item da fatura.")
        List<@NotNull(message = "Informe os dados do item.") @Valid EnergyBillItemRequest> items
) {
}
