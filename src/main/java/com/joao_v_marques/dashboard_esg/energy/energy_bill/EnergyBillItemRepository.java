package com.joao_v_marques.dashboard_esg.energy.energy_bill;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.List;

public interface EnergyBillItemRepository extends JpaRepository<EnergyBillItem, Integer> {

    @EntityGraph(attributePaths = {"itemType", "generationPlant"})
    List<EnergyBillItem> findByBillIdOrderByIdAsc(Integer billId);

    // Itens de uma categoria em todas as faturas (lista de faturas: kWh compensado por fatura). Só o id da fatura é lido,
    // e o proxy LAZY já o tem sem ir ao banco
    List<EnergyBillItem> findByItemTypeCategory(String category);

    // Tipo já usado em alguma fatura: a categoria dele não pode mais mudar
    boolean existsByItemTypeId(Integer itemTypeId);

    // Itens de uma categoria nas faturas do período (dashboard: compensações), com a fonte da usina para o % renovável
    @EntityGraph(attributePaths = {"bill", "generationPlant", "generationPlant.sourceType"})
    List<EnergyBillItem> findByBillReferenceMonthBetweenAndItemTypeCategory(LocalDate start, LocalDate end, String category);

    // Apaga os itens da fatura no PUT, antes de gravar os novos. Em JPQL e não deleteByBillId derivado: o derivado
    // carrega e remove um a um, e no flush o Hibernate executa os INSERTs antes dos DELETEs, estourando a uq_bill_item.
    // flushAutomatically grava antes as alterações pendentes; clearAutomatically desanexa tudo, porque o DELETE em lote
    // não passa pelo contexto de persistência
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM EnergyBillItem i WHERE i.bill.id = :billId")
    void deleteByBillId(@Param("billId") Integer billId);
}
