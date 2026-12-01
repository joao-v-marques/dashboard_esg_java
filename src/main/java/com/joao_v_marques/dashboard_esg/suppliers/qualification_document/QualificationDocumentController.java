package com.joao_v_marques.dashboard_esg.suppliers.qualification_document;

import com.joao_v_marques.dashboard_esg.shared.security.UserPrincipal;
import com.joao_v_marques.dashboard_esg.shared.storage.FileDownloads;
import com.joao_v_marques.dashboard_esg.suppliers.qualification_document.dto.QualificationDocumentRenewRequest;
import com.joao_v_marques.dashboard_esg.suppliers.qualification_document.dto.QualificationDocumentRequest;
import com.joao_v_marques.dashboard_esg.suppliers.qualification_document.dto.QualificationDocumentResponse;
import jakarta.validation.Valid;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.List;

@RestController
@RequestMapping("/api/supplier-qualifications")
public class QualificationDocumentController {

    private final QualificationDocumentService service;

    public QualificationDocumentController(QualificationDocumentService service) {
        this.service = service;
    }

    // GET dos documentos vigentes de todas as fichas (cada um traz o qualificationId), para o controle de vencimentos
    @GetMapping(value = "/documents")
    public List<QualificationDocumentResponse> findAllCurrent() {
        return service.findAllCurrent();
    }

    @GetMapping(value = "/{qualificationId}/documents")
    public List<QualificationDocumentResponse> findAllByQualification(@PathVariable Integer qualificationId) {
        return service.findAllByQualification(qualificationId);
    }

    // GET do arquivo de um documento: PDF e imagens abrem no navegador, o resto baixa (FileDownloads)
    @GetMapping(value = "/{qualificationId}/documents/{documentId}/file")
    public ResponseEntity<Resource> file(@PathVariable Integer qualificationId, @PathVariable Integer documentId) {
        return FileDownloads.of(service.loadFile(qualificationId, documentId));
    }

    @PostMapping(value = "/{qualificationId}/documents", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<QualificationDocumentResponse> create(
            @PathVariable Integer qualificationId,
            @Valid @RequestPart("data") QualificationDocumentRequest request,
            @RequestPart("file") MultipartFile file,
            @AuthenticationPrincipal UserPrincipal currentUser
    ) {
        QualificationDocumentResponse created = service.create(request, currentUser, qualificationId, file);

        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(created.id())
                .toUri();

        return ResponseEntity.created(location).body(created);
    }

    // POST de renovação: cria o documento novo e mantém o renovado como histórico
    @PostMapping(value = "/{qualificationId}/documents/{documentId}/renew", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<QualificationDocumentResponse> renew(
            @PathVariable Integer qualificationId,
            @PathVariable Integer documentId,
            @Valid @RequestPart("data") QualificationDocumentRenewRequest request,
            @RequestPart("file") MultipartFile file,
            @AuthenticationPrincipal UserPrincipal currentUser
    ) {
        QualificationDocumentResponse renewed = service.renew(request, currentUser, qualificationId, documentId, file);

        // A partir da raiz da aplicação: o caminho atual termina em /renew e não serve de base para o novo documento
        URI location = ServletUriComponentsBuilder.fromCurrentContextPath()
                .path("/api/supplier-qualifications/{qualificationId}/documents/{id}")
                .buildAndExpand(qualificationId, renewed.id())
                .toUri();

        return ResponseEntity.created(location).body(renewed);
    }
}
