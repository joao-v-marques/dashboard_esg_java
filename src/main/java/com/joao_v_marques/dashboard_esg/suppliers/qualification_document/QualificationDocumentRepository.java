package com.joao_v_marques.dashboard_esg.suppliers.qualification_document;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface QualificationDocumentRepository extends JpaRepository<QualificationDocument, Integer> {

    @EntityGraph(attributePaths = {"file", "insertedBy", "updatedBy"})
    List<QualificationDocument> findByQualificationIdOrderByCreatedAtAscIdAsc(Integer qualificationId);

    // Documentos vigentes de todas as fichas (renovados ficam de fora: são histórico)
    @EntityGraph(attributePaths = {"file", "insertedBy", "updatedBy"})
    List<QualificationDocument> findByIsCurrentTrueOrderByIdAsc();

    // Busca restrita à ficha: documento de outra ficha é tratado como inexistente
    Optional<QualificationDocument> findByIdAndQualificationId(Integer id, Integer qualificationId);
}
