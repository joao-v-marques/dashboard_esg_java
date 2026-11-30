package com.joao_v_marques.dashboard_esg.suppliers.supplier_registration;

import com.joao_v_marques.dashboard_esg.shared.exceptions.InvalidFileException;
import com.joao_v_marques.dashboard_esg.shared.exceptions.ResourceNotFoundException;
import com.joao_v_marques.dashboard_esg.shared.security.UserPrincipal;
import com.joao_v_marques.dashboard_esg.suppliers.qualification_document.QualificationDocument;
import com.joao_v_marques.dashboard_esg.suppliers.qualification_document.QualificationDocumentService;
import com.joao_v_marques.dashboard_esg.suppliers.qualification_document.dto.QualificationDocumentRequest;
import com.joao_v_marques.dashboard_esg.suppliers.supplier.Supplier;
import com.joao_v_marques.dashboard_esg.suppliers.supplier.SupplierService;
import com.joao_v_marques.dashboard_esg.suppliers.supplier_qualification.SupplierQualification;
import com.joao_v_marques.dashboard_esg.suppliers.supplier_qualification.SupplierQualificationService;
import com.joao_v_marques.dashboard_esg.suppliers.supplier_registration.dto.SupplierRegistrationRequest;
import com.joao_v_marques.dashboard_esg.suppliers.supplier_registration.dto.SupplierRegistrationResponse;
import com.joao_v_marques.dashboard_esg.users.user.User;
import com.joao_v_marques.dashboard_esg.users.user.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.List;

// Cadastro atômico de fornecedor: fornecedor, ficha e documentos são gravados na MESMA transação.
// Os services chamados aqui também são @Transactional (REQUIRED) e entram nesta transação, então qualquer
// exceção desfaz todos os inserts, e o StoredFileService apaga do disco os arquivos já gravados.
// Não capturar exceções dos passos de gravação: a transação ficaria rollback-only e o commit falharia
@Service
public class SupplierRegistrationService {

    private final SupplierService supplierService;
    private final SupplierQualificationService qualificationService;
    private final QualificationDocumentService documentService;
    private final UserRepository userRepository;

    public SupplierRegistrationService(SupplierService supplierService, SupplierQualificationService qualificationService, QualificationDocumentService documentService, UserRepository userRepository) {
        this.supplierService = supplierService;
        this.qualificationService = qualificationService;
        this.documentService = documentService;
        this.userRepository = userRepository;
    }

    @Transactional
    public SupplierRegistrationResponse register(SupplierRegistrationRequest request, List<MultipartFile> files, UserPrincipal currentUser) {
        List<QualificationDocumentRequest> documents = request.documents();

        // 1) Validações sem gravar nada: um envio recusado nunca deixa arquivo no disco
        validateDocuments(documents, files);

        User user = userRepository.findById(currentUser.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Não foi encontrado usuário com o ID informado."));

        // 2) Gravação: fornecedor -> ficha -> documentos (as regras de fornecedor e ficha são validadas antes de qualquer upload)
        Supplier supplier = supplierService.createEntity(request.supplier(), user);
        SupplierQualification qualification = qualificationService.createEntity(supplier, request.qualification(), user);

        List<QualificationDocument> created = new ArrayList<>(documents.size());
        for (int i = 0; i < documents.size(); i++) {
            created.add(documentService.createEntity(qualification, documents.get(i), files.get(i), user));
        }

        return new SupplierRegistrationResponse(
                supplierService.toResponse(supplier),
                qualificationService.toResponse(qualification),
                created.stream().map(documentService::toResponse).toList()
        );
    }

    // Um arquivo por documento, na mesma ordem. O erro indica a posição do documento (1, 2, ...) para o front destacar.
    // Capturar aqui é seguro: nada foi gravado e nenhum método @Transactional foi chamado ainda
    private void validateDocuments(List<QualificationDocumentRequest> documents, List<MultipartFile> files) {
        if (files.size() != documents.size()) {
            throw new IllegalArgumentException("Envie um arquivo para cada documento informado.");
        }

        for (int i = 0; i < documents.size(); i++) {
            String position = "Documento " + (i + 1) + ": ";
            try {
                documentService.validateNew(documents.get(i), files.get(i));
            } catch (InvalidFileException ex) {
                throw new InvalidFileException(position + ex.getMessage());
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException(position + ex.getMessage(), ex);
            }
        }
    }
}
