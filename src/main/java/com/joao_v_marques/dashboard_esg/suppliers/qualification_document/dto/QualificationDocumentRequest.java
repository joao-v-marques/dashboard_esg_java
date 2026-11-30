package com.joao_v_marques.dashboard_esg.suppliers.qualification_document.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

public record QualificationDocumentRequest(

        @NotBlank(message = "Informe o nome do documento.")
        @Size(max = 255, message = "O nome do documento deve conter no máximo 255 caracteres.")
        String name,

        @NotBlank(message = "Informe a descrição do documento.")
        @Size(max = 255, message = "A descrição do documento deve conter no máximo 255 caracteres.")
        String description,

        @NotNull(message = "Informe se o documento possui validade.")
        Boolean hasExpiry,

        // É obrigatório quando hasExpiry = true, ou seja, quando terá lógica de validade, vamos mexer nisso apenas no service
        LocalDate expiryDate,

        @NotNull(message = "Informe se o documento está conforme.")
        Boolean isConformity,

        // Observações gerais, só colocar se o usuário quiser, nada obrigatório
        String notes
) {
}
