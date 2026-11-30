package com.joao_v_marques.dashboard_esg.suppliers.qualification_document;

import com.joao_v_marques.dashboard_esg.shared.exceptions.ResourceNotFoundException;
import com.joao_v_marques.dashboard_esg.shared.security.UserPrincipal;
import com.joao_v_marques.dashboard_esg.shared.storage.FilePolicy;
import com.joao_v_marques.dashboard_esg.shared.storage.FileTypes;
import com.joao_v_marques.dashboard_esg.shared.storage.StoredFile;
import com.joao_v_marques.dashboard_esg.shared.storage.StoredFileService;
import com.joao_v_marques.dashboard_esg.shared.storage.dto.StoredFileResponse;
import com.joao_v_marques.dashboard_esg.suppliers.qualification_document.dto.QualificationDocumentRequest;
import com.joao_v_marques.dashboard_esg.suppliers.qualification_document.dto.QualificationDocumentResponse;
import com.joao_v_marques.dashboard_esg.suppliers.supplier_qualification.SupplierQualification;
import com.joao_v_marques.dashboard_esg.suppliers.supplier_qualification.SupplierQualificationRepository;
import com.joao_v_marques.dashboard_esg.users.user.User;
import com.joao_v_marques.dashboard_esg.users.user.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.util.unit.DataSize;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.Set;

@Service
public class QualificationDocumentService {

    // Documentos que serão permitidos na ficha
    private static final FilePolicy DOCUMENT_POLICY = new FilePolicy(
        Set.of(FileTypes.PDF, FileTypes.JPEG, FileTypes.PNG,
                FileTypes.DOC, FileTypes.DOCX, FileTypes.XLS, FileTypes.XLSX),
        DataSize.ofMegabytes(8)
    );

    private final QualificationDocumentRepository repository;
    private final SupplierQualificationRepository qualificationRepository;
    private final UserRepository userRepository;
    private final StoredFileService storedFileService;

    public QualificationDocumentService(QualificationDocumentRepository repository, SupplierQualificationRepository qualificationRepository, UserRepository userRepository, StoredFileService storedFileService) {
        this.repository = repository;
        this.qualificationRepository = qualificationRepository;
        this.userRepository = userRepository;
        this.storedFileService = storedFileService;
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

    // Função POST (create) para inserção de documentos na qualificação
    @Transactional
    public QualificationDocumentResponse create(
            QualificationDocumentRequest request,
            UserPrincipal currentUser,
            Integer qualificationId,
            MultipartFile file
    ) {
        // Validações da qualificação
        SupplierQualification qualification = qualificationRepository.findById(qualificationId)
                .orElseThrow(() -> new ResourceNotFoundException("Não foi encontrada nenhuma ficha com o ID informado."));
        if (!qualification.getSupplier().isActive()) {
            throw new IllegalArgumentException("Não é possível inserir documentos na ficha de um fornecedor inativo.");
        }

        if (request.hasExpiry() && request.expiryDate() == null) {
            throw new IllegalArgumentException("Informe a data de validade do documento.");
        }

        User user = userRepository.findById(currentUser.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Não foi encontrado usuário com o ID informado."));

        StoredFile storedFile = storedFileService.store(file, DOCUMENT_POLICY, user);

        QualificationDocument document = new QualificationDocument();
        document.setQualification(qualification);
        document.setName(request.name().trim());
        document.setDescription(request.description().trim());
        document.setFile(storedFile);
        document.setHasExpiry(request.hasExpiry());
        document.setExpiryDate(request.hasExpiry() ? request.expiryDate() : null);
        document.setConformity(request.isConformity());
        document.setNotes( StringUtils.hasText(request.notes()) ? request.notes().trim() : null);
        document.setInsertedBy(user);

        repository.save(document);

        return toResponse(document);
    }

    // Função para transformar entidade em dto de response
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
