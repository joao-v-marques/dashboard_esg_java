package com.joao_v_marques.dashboard_esg.energy.generation_record;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDate;
import java.util.List;

public interface EnergyGenerationRecordRepository extends JpaRepository<EnergyGenerationRecord, Integer> {

    // Competência mais recente primeiro, usinas em ordem alfabética dentro dela
    @EntityGraph(attributePaths = {"generationPlant", "insertedBy", "updatedBy"})
    List<EnergyGenerationRecord> findAllByOrderByReferenceMonthDescGenerationPlantNameAsc();

    // Registros do período (dashboard)
    @EntityGraph(attributePaths = {"generationPlant"})
    List<EnergyGenerationRecord> findByReferenceMonthBetween(LocalDate start, LocalDate end);

    // Um registro por usina e competência (uq_generation_plant_month fica como rede de segurança)
    boolean existsByGenerationPlantIdAndReferenceMonth(Integer generationPlantId, LocalDate referenceMonth);

    // Usado no PUT, para validar duplicidade ignorando o próprio registro editado
    boolean existsByGenerationPlantIdAndReferenceMonthAndIdNot(Integer generationPlantId, LocalDate referenceMonth, Integer id);
}
