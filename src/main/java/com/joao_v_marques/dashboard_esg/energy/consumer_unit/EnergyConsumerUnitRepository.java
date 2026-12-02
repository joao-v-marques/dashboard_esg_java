package com.joao_v_marques.dashboard_esg.energy.consumer_unit;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface EnergyConsumerUnitRepository extends JpaRepository<EnergyConsumerUnit, Integer> {

    // Carrega a unidade no mesmo SELECT, evitando o N+1 no toResponse
    @EntityGraph(attributePaths = {"unit"})
    List<EnergyConsumerUnit> findAllByOrderByNameAsc();

    // Validação de duplicidade das colunas UNIQUE
    boolean existsByNameIgnoreCase(String name);

    boolean existsByInstallationNumberIgnoreCase(String installationNumber);

    // Usados no PUT, para validar duplicidade ignorando a própria UC editada
    boolean existsByNameIgnoreCaseAndIdNot(String name, Integer id);

    boolean existsByInstallationNumberIgnoreCaseAndIdNot(String installationNumber, Integer id);
}
