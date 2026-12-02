package com.joao_v_marques.dashboard_esg.energy.energy_bill;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

public interface EnergyBillRepository extends JpaRepository<EnergyBill, Integer> {

    // Lista de faturas em um único SELECT (UC, unidade, arquivo e usuários via JOIN): competência mais recente primeiro
    @EntityGraph(attributePaths = {"consumerUnit", "consumerUnit.unit", "file", "insertedBy", "updatedBy"})
    List<EnergyBill> findAllByOrderByReferenceMonthDescConsumerUnitNameAsc();

    // Detalhe da fatura com as mesmas associações da lista (os itens vêm do EnergyBillItemRepository)
    @EntityGraph(attributePaths = {"consumerUnit", "consumerUnit.unit", "file", "insertedBy", "updatedBy"})
    Optional<EnergyBill> findWithDetailsById(Integer id);

    // Uma fatura por UC e competência (uq_bill_consumer_unit_month fica como rede de segurança)
    boolean existsByConsumerUnitIdAndReferenceMonth(Integer consumerUnitId, LocalDate referenceMonth);

    // Usado no PUT, para validar duplicidade ignorando a própria fatura editada
    boolean existsByConsumerUnitIdAndReferenceMonthAndIdNot(Integer consumerUnitId, LocalDate referenceMonth, Integer id);

    // Existe competência mais nova na UC? Se não, a constante desta fatura vira a sugestão da UC
    boolean existsByConsumerUnitIdAndReferenceMonthAfter(Integer consumerUnitId, LocalDate referenceMonth);

    // Faturas do período (dashboard), com UC e unidade para o resumo por UC
    @EntityGraph(attributePaths = {"consumerUnit", "consumerUnit.unit"})
    List<EnergyBill> findByReferenceMonthBetween(LocalDate start, LocalDate end);

    // Anos com fatura, para o select de ano-base do dashboard. Em JPQL porque a query derivada não extrai o ano
    @Query("SELECT DISTINCT YEAR(b.referenceMonth) FROM EnergyBill b ORDER BY YEAR(b.referenceMonth) DESC")
    List<Integer> findAvailableYears();
}
