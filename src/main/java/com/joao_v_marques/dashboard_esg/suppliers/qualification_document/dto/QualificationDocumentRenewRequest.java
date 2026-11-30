package com.joao_v_marques.dashboard_esg.suppliers.qualification_document.dto;

import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;

// Renovação de um documento com validade: nome, descrição e has_expiry são herdados do documento renovado
public record QualificationDocumentRenewRequest(

        // Precisa ser posterior à validade do documento renovado, regra validada no service
        @NotNull(message = "Informe a nova data de validade do documento.")
        LocalDate expiryDate,

        @NotNull(message = "Informe se o documento está conforme.")
        Boolean isConformity,

        // Observações gerais, só colocar se o usuário quiser, nada obrigatório
        String notes
) {
}
