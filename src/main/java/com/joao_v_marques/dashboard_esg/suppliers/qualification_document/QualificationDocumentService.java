package com.joao_v_marques.dashboard_esg.suppliers.qualification_document;

import com.joao_v_marques.dashboard_esg.shared.exceptions.ResourceNotFoundException;
import com.joao_v_marques.dashboard_esg.shared.security.UserPrincipal;
import com.joao_v_marques.dashboard_esg.shared.storage.FilePolicy;
import com.joao_v_marques.dashboard_esg.shared.storage.FileTypes;
import com.joao_v_marques.dashboard_esg.shared.storage.StoredFile;
import com.joao_v_marques.dashboard_esg.shared.storage.StoredFileService;
import com.joao_v_marques.dashboard_esg.shared.storage.dto.FileContent;
import com.joao_v_marques.dashboard_esg.shared.storage.dto.StoredFileResponse;
import com.joao_v_marques.dashboard_esg.suppliers.qualification_document.dto.QualificationDocumentRenewRequest;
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

import java.time.OffsetDateTime;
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

    // GET dos documentos vigentes (não renovados) de todas as fichas: base do controle de vencimentos
    @Transactional(readOnly = true)
    public List<QualificationDocumentResponse> findAllCurrent() {
        return repository.findByIsCurrentTrueOrderByIdAsc()
                .stream()
                .map(this::toResponse)
                .toList();
    }

    // Conteúdo do arquivo de um documento (vigente ou histórico), restrito à ficha informada
    @Transactional(readOnly = true)
    public FileContent loadFile(Integer qualificationId, Integer documentId) {
        QualificationDocument document = repository.findByIdAndQualificationId(documentId, qualificationId)
                .orElseThrow(() -> new ResourceNotFoundException("Não foi encontrado nenhum documento com o ID informado nesta ficha."));

        return storedFileService.load(document.getFile());
    }

    // Função POST (create) para inserção de documentos na qualificação
    @Transactional
    public QualificationDocumentResponse create(
            QualificationDocumentRequest request,
            UserPrincipal currentUser,
            Integer qualificationId,
            MultipartFile file
    ) {
        SupplierQualification qualification = findQualificationOfActiveSupplier(qualificationId);

        validateNew(request, file);

        User user = findUser(currentUser);

        return toResponse(createEntity(qualification, request, file, user));
    }

    // Validações de um documento novo sem gravar nada (nem banco, nem disco). No cadastro atômico roda para todos
    // os documentos antes do primeiro upload, assim um envio recusado nunca deixa arquivo no disco
    public void validateNew(QualificationDocumentRequest request, MultipartFile file) {
        validateExpiry(request);
        storedFileService.validate(file, DOCUMENT_POLICY);
    }

    // Grava o arquivo e o documento na ficha, devolvendo a entidade: reaproveitado pelo cadastro atômico.
    // Se a transação der rollback depois daqui, o StoredFileService apaga o arquivo do disco
    @Transactional
    public QualificationDocument createEntity(
            SupplierQualification qualification,
            QualificationDocumentRequest request,
            MultipartFile file,
            User user
    ) {
        validateExpiry(request);

        StoredFile storedFile = storedFileService.store(file, DOCUMENT_POLICY, user);

        QualificationDocument document = new QualificationDocument();
        document.setQualification(qualification);
        document.setName(request.name().trim());
        document.setDescription(request.description().trim());
        document.setFile(storedFile);
        document.setHasExpiry(request.hasExpiry());
        document.setExpiryDate(request.hasExpiry() ? request.expiryDate() : null);
        document.setConformity(request.isConformity());
        document.setNotes(normalizeNotes(request.notes()));
        document.setInsertedBy(user);

        return repository.save(document);
    }

    // Função POST (renew) para renovar um documento com validade: o antigo é mantido como histórico (is_current = false)
    // e o novo aponta para ele em replaces_document_id, herdando nome e descrição
    @Transactional
    public QualificationDocumentResponse renew(
            QualificationDocumentRenewRequest request,
            UserPrincipal currentUser,
            Integer qualificationId,
            Integer documentId,
            MultipartFile file
    ) {
        SupplierQualification qualification = findQualificationOfActiveSupplier(qualificationId);

        QualificationDocument previous = repository.findByIdAndQualificationId(documentId, qualificationId)
                .orElseThrow(() -> new ResourceNotFoundException("Não foi encontrado nenhum documento com o ID informado nesta ficha."));

        // Validações de regra de negócio antes do upload: requisição recusada nunca grava arquivo no disco
        if (!previous.isCurrent()) {
            throw new IllegalArgumentException("Este documento já foi renovado.");
        }
        if (!previous.isHasExpiry()) {
            throw new IllegalArgumentException("Somente documentos com validade podem ser renovados.");
        }
        if (!request.expiryDate().isAfter(previous.getExpiryDate())) {
            throw new IllegalArgumentException("A nova validade deve ser posterior à validade do documento renovado.");
        }

        User user = findUser(currentUser);

        StoredFile storedFile = storedFileService.store(file, DOCUMENT_POLICY, user);

        // O documento renovado sai de vigência; quem renovou fica registrado como última alteração
        previous.setCurrent(false);
        previous.setUpdatedAt(OffsetDateTime.now());
        previous.setUpdatedBy(user);

        QualificationDocument renewed = new QualificationDocument();
        renewed.setQualification(qualification);
        renewed.setName(previous.getName());
        renewed.setDescription(previous.getDescription());
        renewed.setFile(storedFile);
        renewed.setHasExpiry(true);
        renewed.setExpiryDate(request.expiryDate());
        renewed.setReplacesDocument(previous);
        renewed.setConformity(request.isConformity());
        renewed.setNotes(normalizeNotes(request.notes()));
        renewed.setInsertedBy(user);

        // Renovações simultâneas do mesmo documento esbarram na uq_document_replaces -> 409 e rollback do arquivo
        repository.save(renewed);

        return toResponse(renewed);
    }

    // Valida se a ficha existe e se o fornecedor ainda está ativo para receber documentos
    private SupplierQualification findQualificationOfActiveSupplier(Integer qualificationId) {
        SupplierQualification qualification = qualificationRepository.findById(qualificationId)
                .orElseThrow(() -> new ResourceNotFoundException("Não foi encontrada nenhuma ficha com o ID informado."));
        if (!qualification.getSupplier().isActive()) {
            throw new IllegalArgumentException("Não é possível inserir documentos na ficha de um fornecedor inativo.");
        }

        return qualification;
    }

    // Com validade, a data é obrigatória
    private void validateExpiry(QualificationDocumentRequest request) {
        if (request.hasExpiry() && request.expiryDate() == null) {
            throw new IllegalArgumentException("Informe a data de validade do documento.");
        }
    }

    private User findUser(UserPrincipal currentUser) {
        return userRepository.findById(currentUser.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Não foi encontrado usuário com o ID informado."));
    }

    // Observação é opcional: texto em branco vira null
    private String normalizeNotes(String notes) {
        return StringUtils.hasText(notes) ? notes.trim() : null;
    }

    // Função para transformar entidade em dto de response
    public QualificationDocumentResponse toResponse(QualificationDocument document) {
        // replacesDocument só existe em renovações e updatedBy só depois de uma edição/renovação: os dois podem ser null
        QualificationDocument replaces = document.getReplacesDocument();
        boolean wasUpdated = document.getUpdatedBy() != null;

        return new QualificationDocumentResponse(
                document.getId(),
                // getId() de um proxy lazy não dispara consulta
                document.getQualification().getId(),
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
