package com.joao_v_marques.dashboard_esg.suppliers.qualification_document;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface QualificationDocumentRepository extends JpaRepository<QualificationDocument, Integer> {

    @EntityGraph(attributePaths = {"file", "insertedBy", "updatedBy"})
    List<QualificationDocument> findByQualificationIdOrderByCreatedAtAscIdAsc(Integer qualificationId);
}
