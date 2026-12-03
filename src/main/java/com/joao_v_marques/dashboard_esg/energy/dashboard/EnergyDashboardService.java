package com.joao_v_marques.dashboard_esg.energy.dashboard;

import com.joao_v_marques.dashboard_esg.energy.consumer_unit.EnergyConsumerUnit;
import com.joao_v_marques.dashboard_esg.energy.dashboard.dto.ConsumerUnitEnergyResponse;
import com.joao_v_marques.dashboard_esg.energy.dashboard.dto.EnergyDashboardResponse;
import com.joao_v_marques.dashboard_esg.energy.dashboard.dto.EnergyTotalsResponse;
import com.joao_v_marques.dashboard_esg.energy.dashboard.dto.MonthlyEnergyResponse;
import com.joao_v_marques.dashboard_esg.energy.dashboard.dto.PlantGenerationResponse;
import com.joao_v_marques.dashboard_esg.energy.energy_bill.EnergyBill;
import com.joao_v_marques.dashboard_esg.energy.energy_bill.EnergyBillItem;
import com.joao_v_marques.dashboard_esg.energy.energy_bill.EnergyBillItemRepository;
import com.joao_v_marques.dashboard_esg.energy.energy_bill.EnergyBillRepository;
import com.joao_v_marques.dashboard_esg.energy.energy_bill_item_type.EnergyBillItemType;
import com.joao_v_marques.dashboard_esg.energy.generation_plant.EnergyGenerationPlant;
import com.joao_v_marques.dashboard_esg.energy.generation_plant.EnergyGenerationPlantRepository;
import com.joao_v_marques.dashboard_esg.energy.generation_record.EnergyGenerationRecord;
import com.joao_v_marques.dashboard_esg.energy.generation_record.EnergyGenerationRecordRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.Year;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

// Indicadores do módulo de energia. Busca as faturas, compensações e leituras de inversor do ano e agrega aqui em Java,
// sem SQL de agregação: os volumes são pequenos (uma fatura por UC por mês) e as regras ficam legíveis num lugar só
@Service
public class EnergyDashboardService {

    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);

    private final EnergyBillRepository billRepository;
    private final EnergyBillItemRepository itemRepository;
    private final EnergyGenerationRecordRepository generationRecordRepository;
    private final EnergyGenerationPlantRepository plantRepository;

    public EnergyDashboardService(EnergyBillRepository billRepository, EnergyBillItemRepository itemRepository, EnergyGenerationRecordRepository generationRecordRepository, EnergyGenerationPlantRepository plantRepository) {
        this.billRepository = billRepository;
        this.itemRepository = itemRepository;
        this.generationRecordRepository = generationRecordRepository;
        this.plantRepository = plantRepository;
    }

    @Transactional(readOnly = true)
    public EnergyDashboardResponse getDashboard(Integer year) {
        int baseYear = (year != null) ? year : Year.now().getValue();
        // Fora dessa faixa o LocalDate.of estoura (500); nenhum ano real de fatura passa perto dela
        if (baseYear < 1900 || baseYear > 9999) {
            throw new IllegalArgumentException("Informe um ano válido.");
        }
        LocalDate start = LocalDate.of(baseYear, 1, 1);
        LocalDate end = LocalDate.of(baseYear, 12, 1);

        List<EnergyBill> bills = billRepository.findByReferenceMonthBetween(start, end);
        List<EnergyBillItem> compensations = itemRepository.findByBillReferenceMonthBetweenAndItemTypeCategory(start, end, EnergyBillItemType.COMPENSATION);
        List<EnergyGenerationRecord> records = generationRecordRepository.findByReferenceMonthBetween(start, end);
        List<EnergyGenerationPlant> plants = plantRepository.findAllByOrderByNameAsc();
        List<Integer> availableYears = billRepository.findAvailableYears();

        List<MonthlyEnergyResponse> months = monthly(baseYear, bills, compensations, records, plants);
        List<ConsumerUnitEnergyResponse> consumerUnits = byConsumerUnit(bills, compensations);

        return new EnergyDashboardResponse(
                baseYear,
                availableYears.isEmpty() ? List.of(baseYear) : availableYears,
                totals(months, consumerUnits),
                months,
                consumerUnits
        );
    }

    private List<MonthlyEnergyResponse> monthly(int year, List<EnergyBill> bills, List<EnergyBillItem> compensations,
                                                List<EnergyGenerationRecord> records, List<EnergyGenerationPlant> plants) {
        Map<LocalDate, List<EnergyBill>> billsByMonth = bills.stream()
                .collect(Collectors.groupingBy(EnergyBill::getReferenceMonth));
        Map<LocalDate, List<EnergyBillItem>> compensationsByMonth = compensations.stream()
                .collect(Collectors.groupingBy(item -> item.getBill().getReferenceMonth()));
        // Uma leitura por usina e mês (uq_generation_plant_month): indexada pelo id da usina
        Map<LocalDate, Map<Integer, EnergyGenerationRecord>> recordsByMonth = records.stream()
                .collect(Collectors.groupingBy(EnergyGenerationRecord::getReferenceMonth,
                        Collectors.toMap(record -> record.getGenerationPlant().getId(), record -> record)));

        List<MonthlyEnergyResponse> months = new ArrayList<>(12);
        for (int month = 1; month <= 12; month++) {
            LocalDate referenceMonth = LocalDate.of(year, month, 1);
            List<EnergyBill> monthBills = billsByMonth.getOrDefault(referenceMonth, List.of());
            List<EnergyBillItem> monthCompensations = compensationsByMonth.getOrDefault(referenceMonth, List.of());

            List<PlantGenerationResponse> generation = plantGeneration(referenceMonth, plants, monthBills,
                    recordsByMonth.getOrDefault(referenceMonth, Map.of()));

            BigDecimal consumed = sum(monthBills.stream().map(EnergyBill::getConsumedKwh));
            BigDecimal renewable = renewableKwh(monthCompensations);

            months.add(new MonthlyEnergyResponse(
                    referenceMonth,
                    monthBills.size(),
                    consumed,
                    sum(generation.stream().map(PlantGenerationResponse::generatedKwh)),
                    sum(monthCompensations.stream().map(EnergyBillItem::getKwh)),
                    renewable,
                    percentage(renewable, consumed),
                    sum(monthBills.stream().map(EnergyBill::getTotalAmount)),
                    compensatedAmount(monthCompensations),
                    generation
            ));
        }

        return months;
    }

    // Energia gerada por usina no mês: a leitura do inversor tem prioridade (inclui o autoconsumo). Sem ela, o injected_kwh
    // da fatura da UC só serve quando a usina é a única da UC em operação no mês: com mais de uma, a fatura não diz
    // quanto veio de cada usina, e a usina fica sem valor em vez de receber um número inventado
    private List<PlantGenerationResponse> plantGeneration(LocalDate referenceMonth, List<EnergyGenerationPlant> plants,
                                                          List<EnergyBill> monthBills, Map<Integer, EnergyGenerationRecord> recordsByPlant) {
        List<PlantGenerationResponse> generation = new ArrayList<>(plants.size());

        for (EnergyGenerationPlant plant : plants) {
            EnergyGenerationRecord record = recordsByPlant.get(plant.getId());
            if (record != null) {
                generation.add(new PlantGenerationResponse(plant.getId(), plant.getName(), record.getGrossGenerationKwh(), "INVERTER"));
                continue;
            }

            BigDecimal injected = isOnlyOperatingPlantOfUnit(plant, plants, referenceMonth)
                    ? injectedKwhOfUnit(plant.getConsumerUnit().getId(), monthBills)
                    : null;

            generation.add(new PlantGenerationResponse(plant.getId(), plant.getName(), injected, injected != null ? "BILL" : null));
        }

        return generation;
    }

    // Ignora is_active de propósito: o dashboard é histórico, e uma usina desativada hoje gerava naquele mês
    private boolean isOnlyOperatingPlantOfUnit(EnergyGenerationPlant plant, List<EnergyGenerationPlant> plants, LocalDate referenceMonth) {
        if (!plant.isOperatingIn(referenceMonth)) {
            return false;
        }

        Integer consumerUnitId = plant.getConsumerUnit().getId();
        long operating = plants.stream()
                .filter(other -> other.getConsumerUnit().getId().equals(consumerUnitId) && other.isOperatingIn(referenceMonth))
                .count();

        return operating == 1;
    }

    private BigDecimal injectedKwhOfUnit(Integer consumerUnitId, List<EnergyBill> monthBills) {
        return monthBills.stream()
                .filter(bill -> bill.getConsumerUnit().getId().equals(consumerUnitId))
                .map(EnergyBill::getInjectedKwh)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }

    // Totais do ano: toda fatura cai em um dos 12 meses, então os totais são a soma dos meses (a geração já vem
    // resolvida por usina); o % é recalculado das somas do ano, não é média dos percentuais mensais
    // O saldo de créditos não é soma de meses: é a soma do saldo atual de cada UC (o da última fatura que informou)
    private EnergyTotalsResponse totals(List<MonthlyEnergyResponse> months, List<ConsumerUnitEnergyResponse> consumerUnits) {
        BigDecimal consumed = sum(months.stream().map(MonthlyEnergyResponse::consumedKwh));
        BigDecimal renewable = sum(months.stream().map(MonthlyEnergyResponse::renewableCompensatedKwh));
        List<BigDecimal> balances = consumerUnits.stream()
                .map(ConsumerUnitEnergyResponse::creditBalanceKwh)
                .filter(Objects::nonNull)
                .toList();

        return new EnergyTotalsResponse(
                months.stream().mapToInt(MonthlyEnergyResponse::billCount).sum(),
                consumed,
                sum(months.stream().map(MonthlyEnergyResponse::generatedKwh)),
                sum(months.stream().map(MonthlyEnergyResponse::compensatedKwh)),
                renewable,
                percentage(renewable, consumed),
                sum(months.stream().map(MonthlyEnergyResponse::totalAmount)),
                sum(months.stream().map(MonthlyEnergyResponse::compensatedAmount)),
                balances.isEmpty() ? null : sum(balances.stream())
        );
    }

    // Resumo por UC, em ordem alfabética: só as UCs com fatura no ano
    private List<ConsumerUnitEnergyResponse> byConsumerUnit(List<EnergyBill> bills, List<EnergyBillItem> compensations) {
        Map<Integer, List<EnergyBill>> billsByUnit = bills.stream()
                .collect(Collectors.groupingBy(bill -> bill.getConsumerUnit().getId()));
        // getId() do proxy da UC não dispara consulta
        Map<Integer, List<EnergyBillItem>> compensationsByUnit = compensations.stream()
                .collect(Collectors.groupingBy(item -> item.getBill().getConsumerUnit().getId()));

        return billsByUnit.values()
                .stream()
                .map(unitBills -> {
                    EnergyConsumerUnit consumerUnit = unitBills.getFirst().getConsumerUnit();
                    List<EnergyBillItem> unitCompensations = compensationsByUnit.getOrDefault(consumerUnit.getId(), List.of());
                    BigDecimal consumed = sum(unitBills.stream().map(EnergyBill::getConsumedKwh));
                    BigDecimal renewable = renewableKwh(unitCompensations);

                    return new ConsumerUnitEnergyResponse(
                            consumerUnit.getId(),
                            consumerUnit.getName(),
                            consumerUnit.getUnit().getName(),
                            unitBills.size(),
                            consumed,
                            sum(unitBills.stream().map(EnergyBill::getInjectedKwh)),
                            sum(unitCompensations.stream().map(EnergyBillItem::getKwh)),
                            renewable,
                            percentage(renewable, consumed),
                            sum(unitBills.stream().map(EnergyBill::getTotalAmount)),
                            compensatedAmount(unitCompensations),
                            latestCreditBalance(unitBills)
                    );
                })
                .sorted(Comparator.comparing(ConsumerUnitEnergyResponse::consumerUnitName))
                .toList();
    }

    // kWh compensados que vieram de usina com fonte renovável (numerador do % renovável)
    private BigDecimal renewableKwh(List<EnergyBillItem> compensations) {
        return sum(compensations.stream()
                .filter(item -> item.getGenerationPlant().getSourceType().isRenewable())
                .map(EnergyBillItem::getKwh));
    }

    // Quanto as compensações abateram da conta: os itens vêm negativos (R$) e o dashboard mostra o valor positivo
    private BigDecimal compensatedAmount(List<EnergyBillItem> compensations) {
        return sum(compensations.stream().map(EnergyBillItem::getAmount)).negate();
    }

    // Saldo de créditos da UC: o da fatura mais recente do ano que informou saldo (credit_balance_kwh é opcional)
    private BigDecimal latestCreditBalance(List<EnergyBill> unitBills) {
        return unitBills.stream()
                .filter(bill -> bill.getCreditBalanceKwh() != null)
                .max(Comparator.comparing(EnergyBill::getReferenceMonth))
                .map(EnergyBill::getCreditBalanceKwh)
                .orElse(null);
    }

    // Valores opcionais (injected_kwh, geração sem dado) entram como ausentes, não como zero
    private BigDecimal sum(Stream<BigDecimal> values) {
        return values.filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    // % sempre recalculado a partir do numerador/denominador brutos, nunca guardado pronto
    private BigDecimal percentage(BigDecimal part, BigDecimal total) {
        if (total.signum() == 0) {
            return BigDecimal.ZERO;
        }

        return part.multiply(ONE_HUNDRED).divide(total, 2, RoundingMode.HALF_UP);
    }
}
