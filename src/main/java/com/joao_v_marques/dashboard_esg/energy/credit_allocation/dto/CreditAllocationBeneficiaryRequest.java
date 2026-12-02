package com.joao_v_marques.dashboard_esg.energy.credit_allocation.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;

// Uma UC beneficiária do rateio: vira uma linha em energy_credit_allocations
public record CreditAllocationBeneficiaryRequest(
        @NotNull(message = "Informe a UC beneficiária.")
        @Positive(message = "Informe uma UC beneficiária válida.")
        Integer consumerUnitId,

        @NotNull(message = "Informe o percentual da UC beneficiária.")
        @DecimalMin(value = "0", inclusive = false, message = "O percentual deve ser maior que zero.")
        @DecimalMax(value = "100", message = "O percentual deve ser no máximo 100.")
        @Digits(integer = 3, fraction = 2, message = "O percentual deve conter no máximo 2 casas decimais.")
        BigDecimal percentage
) {
}
