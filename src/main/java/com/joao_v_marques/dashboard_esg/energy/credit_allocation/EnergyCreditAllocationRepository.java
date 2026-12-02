package com.joao_v_marques.dashboard_esg.energy.credit_allocation;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface EnergyCreditAllocationRepository extends JpaRepository<EnergyCreditAllocation, Integer> {

    // Histórico da usina: vigência mais recente primeiro, beneficiários em ordem alfabética dentro dela
    @EntityGraph(attributePaths = {"beneficiaryConsumerUnit", "insertedBy", "updatedBy"})
    List<EnergyCreditAllocation> findByGenerationPlantIdOrderByValidFromDescBeneficiaryConsumerUnitNameAsc(Integer generationPlantId);

    // Linhas do rateio vigente da usina (as que um rateio novo encerra)
    List<EnergyCreditAllocation> findByGenerationPlantIdAndValidUntilIsNull(Integer generationPlantId);
}
