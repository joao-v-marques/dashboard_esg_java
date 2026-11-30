package com.joao_v_marques.dashboard_esg.suppliers.qualification_document.dto;

import com.joao_v_marques.dashboard_esg.shared.storage.dto.StoredFileResponse;

import java.time.LocalDate;
import java.time.OffsetDateTime;

public record QualificationDocumentResponse(
        Integer id,
        String name,
        String description,
        StoredFileResponse file,
        boolean hasExpiry,
        LocalDate expiryDate,
        Integer replacesDocumentId,
        boolean isCurrent,
        boolean isConformity,
        String notes,
        Integer insertedById,
        String insertedByName,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt,
        Integer updatedById,
        String updatedByName
) {
}
