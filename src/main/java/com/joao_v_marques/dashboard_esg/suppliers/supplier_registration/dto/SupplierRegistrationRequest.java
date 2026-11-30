package com.joao_v_marques.dashboard_esg.suppliers.supplier_registration.dto;

import com.joao_v_marques.dashboard_esg.suppliers.qualification_document.dto.QualificationDocumentRequest;
import com.joao_v_marques.dashboard_esg.suppliers.supplier.dto.SupplierRequest;
import com.joao_v_marques.dashboard_esg.suppliers.supplier_qualification.dto.QualificationDetailsRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

// Cadastro atômico de um fornecedor novo: fornecedor, ficha de qualificação e documentos entram juntos ou nada entra.
// Os arquivos vêm na parte "files" do multipart, um por documento e na mesma ordem da lista documents
public record SupplierRegistrationRequest(

        @NotNull(message = "Informe os dados do fornecedor.")
        @Valid
        SupplierRequest supplier,

        @NotNull(message = "Informe os dados da ficha de qualificação.")
        @Valid
        QualificationDetailsRequest qualification,

        @NotEmpty(message = "Informe ao menos um documento da qualificação.")
        @Size(max = 10, message = "Informe no máximo 10 documentos por cadastro.")
        List<@NotNull(message = "Informe os dados do documento.") @Valid QualificationDocumentRequest> documents
) {
}
