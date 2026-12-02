package com.joao_v_marques.dashboard_esg.energy.energy_source_type;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface EnergySourceTypeRepository extends JpaRepository<EnergySourceType, Integer> {

    List<EnergySourceType> findAllByOrderByNameAsc();

    // Validação de duplicidade das colunas UNIQUE
    boolean existsByNameIgnoreCase(String name);

    boolean existsByCodeIgnoreCase(String code);

    // Usados no PUT, para validar duplicidade ignorando a própria fonte editada
    boolean existsByNameIgnoreCaseAndIdNot(String name, Integer id);

    boolean existsByCodeIgnoreCaseAndIdNot(String code, Integer id);
}
