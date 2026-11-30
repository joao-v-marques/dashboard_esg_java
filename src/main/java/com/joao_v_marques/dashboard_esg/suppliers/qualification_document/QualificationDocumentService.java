package com.joao_v_marques.dashboard_esg.suppliers.qualification_document;

import com.joao_v_marques.dashboard_esg.shared.exceptions.ResourceNotFoundException;
import com.joao_v_marques.dashboard_esg.shared.storage.dto.StoredFileResponse;
import com.joao_v_marques.dashboard_esg.suppliers.qualification_document.dto.QualificationDocumentResponse;
import com.joao_v_marques.dashboard_esg.suppliers.supplier_qualification.SupplierQualificationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class QualificationDocumentService {

    private final QualificationDocumentRepository repository;
    private final SupplierQualificationRepository qualificationRepository;

    public QualificationDocumentService(QualificationDocumentRepository repository, SupplierQualificationRepository qualificationRepository) {
        this.repository = repository;
        this.qualificationRepository = qualificationRepository;
    }

    // GET de todos os documentos de uma ficha de qualificação
    @Transactional(readOnly = true)
    public List<QualificationDocumentResponse> findAllByQualification(Integer qualificationId) {
        if (!qualificationRepository.existsById(qualificationId)) {
            throw new ResourceNotFoundException("Não foi encontrada nenhuma ficha de qualificação com o ID informado.");
        }

        return repository.findByQualificationIdOrderByCreatedAtAscIdAsc(qualificationId)
                .stream()
                .map(this::toResponse)
                .toList();
    }

    private QualificationDocumentResponse toResponse(QualificationDocument document) {
        // replacesDocument só existe em renovações e updatedBy só depois de uma edição/renovação: os dois podem ser null
        QualificationDocument replaces = document.getReplacesDocument();
        boolean wasUpdated = document.getUpdatedBy() != null;

        return new QualificationDocumentResponse(
                document.getId(),
                document.getName(),
                document.getDescription(),
                StoredFileResponse.from(document.getFile()),
                document.isHasExpiry(),
                document.getExpiryDate(),
                replaces != null ? replaces.getId() : null,
                document.isCurrent(),
                document.isConformity(),
                document.getNotes(),
                document.getInsertedBy().getId(),
                document.getInsertedBy().getName(),
                document.getCreatedAt(),
                document.getUpdatedAt(),
                wasUpdated ? document.getUpdatedBy().getId() : null,
                wasUpdated ? document.getUpdatedBy().getName() : null
        );
    }
}
