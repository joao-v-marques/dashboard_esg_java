package com.joao_v_marques.dashboard_esg.energy.credit_allocation.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;
import java.util.List;

// Rateio novo de uma usina: encerra o vigente na véspera do validFrom
public record CreditAllocationRequest(
        @NotNull(message = "Informe o início da vigência do rateio.")
        LocalDate validFrom,

        String notes,

        @NotEmpty(message = "Informe ao menos uma UC beneficiária.")
        List<@NotNull(message = "Informe os dados da UC beneficiária.") @Valid CreditAllocationBeneficiaryRequest> beneficiaries
) {
}
