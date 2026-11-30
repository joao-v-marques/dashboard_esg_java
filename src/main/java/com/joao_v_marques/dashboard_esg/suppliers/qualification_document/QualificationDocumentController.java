package com.joao_v_marques.dashboard_esg.suppliers.qualification_document;

import com.joao_v_marques.dashboard_esg.suppliers.qualification_document.dto.QualificationDocumentResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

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
}
