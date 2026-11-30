package com.joao_v_marques.dashboard_esg.suppliers.qualification_document;

import com.joao_v_marques.dashboard_esg.shared.security.UserPrincipal;
import com.joao_v_marques.dashboard_esg.suppliers.qualification_document.dto.QualificationDocumentRequest;
import com.joao_v_marques.dashboard_esg.suppliers.qualification_document.dto.QualificationDocumentResponse;
import jakarta.validation.Valid;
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

    @GetMapping(value = "/{qualificationId}/documents")
    public List<QualificationDocumentResponse> findAllByQualification(@PathVariable Integer qualificationId) {
        return service.findAllByQualification(qualificationId);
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
}
