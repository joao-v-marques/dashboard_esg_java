package com.joao_v_marques.dashboard_esg.energy.energy_bill_item_type;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface EnergyBillItemTypeRepository extends JpaRepository<EnergyBillItemType, Integer> {

    List<EnergyBillItemType> findAllByOrderByNameAsc();

    // Validação de duplicidade das colunas UNIQUE
    boolean existsByNameIgnoreCase(String name);

    boolean existsByCodeIgnoreCase(String code);

    // Usados no PUT, para validar duplicidade ignorando o próprio tipo editado
    boolean existsByNameIgnoreCaseAndIdNot(String name, Integer id);

    boolean existsByCodeIgnoreCaseAndIdNot(String code, Integer id);
}
