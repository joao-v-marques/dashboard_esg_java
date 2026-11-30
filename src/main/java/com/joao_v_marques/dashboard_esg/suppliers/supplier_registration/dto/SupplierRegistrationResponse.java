package com.joao_v_marques.dashboard_esg.suppliers.supplier_registration.dto;

import com.joao_v_marques.dashboard_esg.suppliers.qualification_document.dto.QualificationDocumentResponse;
import com.joao_v_marques.dashboard_esg.suppliers.supplier.dto.SupplierResponse;
import com.joao_v_marques.dashboard_esg.suppliers.supplier_qualification.dto.SupplierQualificationResponse;

import java.util.List;

public record SupplierRegistrationResponse(
        SupplierResponse supplier,
        SupplierQualificationResponse qualification,
        List<QualificationDocumentResponse> documents
) {
}
