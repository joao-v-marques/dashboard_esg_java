package com.joao_v_marques.dashboard_esg.energy.generation_plant;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface EnergyGenerationPlantRepository extends JpaRepository<EnergyGenerationPlant, Integer> {

    // Carrega UC e fonte no mesmo SELECT, evitando o N+1 no toResponse (e no dashboard)
    @EntityGraph(attributePaths = {"consumerUnit", "sourceType"})
    List<EnergyGenerationPlant> findAllByOrderByNameAsc();

    // Usinas ativas da UC: decidem se a fatura exige as leituras de injeção
    List<EnergyGenerationPlant> findByConsumerUnitIdAndIsActiveTrue(Integer consumerUnitId);

    // Validação de duplicidade das colunas UNIQUE
    boolean existsByNameIgnoreCase(String name);

    boolean existsByCodeIgnoreCase(String code);

    // Usados no PUT, para validar duplicidade ignorando a própria usina editada
    boolean existsByNameIgnoreCaseAndIdNot(String name, Integer id);

    boolean existsByCodeIgnoreCaseAndIdNot(String code, Integer id);
}
