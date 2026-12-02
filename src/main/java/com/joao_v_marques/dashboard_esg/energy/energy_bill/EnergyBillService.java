package com.joao_v_marques.dashboard_esg.energy.energy_bill;

import com.joao_v_marques.dashboard_esg.energy.consumer_unit.EnergyConsumerUnit;
import com.joao_v_marques.dashboard_esg.energy.consumer_unit.EnergyConsumerUnitRepository;
import com.joao_v_marques.dashboard_esg.energy.energy_bill.dto.EnergyBillItemRequest;
import com.joao_v_marques.dashboard_esg.energy.energy_bill.dto.EnergyBillItemResponse;
import com.joao_v_marques.dashboard_esg.energy.energy_bill.dto.EnergyBillRequest;
import com.joao_v_marques.dashboard_esg.energy.energy_bill.dto.EnergyBillResponse;
import com.joao_v_marques.dashboard_esg.energy.energy_bill.dto.EnergyBillSummaryResponse;
import com.joao_v_marques.dashboard_esg.energy.energy_bill_item_type.EnergyBillItemType;
import com.joao_v_marques.dashboard_esg.energy.energy_bill_item_type.EnergyBillItemTypeRepository;
import com.joao_v_marques.dashboard_esg.energy.generation_plant.EnergyGenerationPlant;
import com.joao_v_marques.dashboard_esg.energy.generation_plant.EnergyGenerationPlantRepository;
import com.joao_v_marques.dashboard_esg.shared.exceptions.ConflictException;
import com.joao_v_marques.dashboard_esg.shared.exceptions.ResourceNotFoundException;
import com.joao_v_marques.dashboard_esg.shared.security.UserPrincipal;
import com.joao_v_marques.dashboard_esg.shared.storage.FilePolicy;
import com.joao_v_marques.dashboard_esg.shared.storage.FileTypes;
import com.joao_v_marques.dashboard_esg.shared.storage.StoredFileService;
import com.joao_v_marques.dashboard_esg.shared.storage.dto.FileContent;
import com.joao_v_marques.dashboard_esg.shared.storage.dto.StoredFileResponse;
import com.joao_v_marques.dashboard_esg.users.user.User;
import com.joao_v_marques.dashboard_esg.users.user.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import org.springframework.util.unit.DataSize;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

// Lançamento de fatura: fatura, itens e PDF gravados na MESMA transação. Toda validação roda antes do upload,
// assim um envio recusado nunca grava arquivo no disco; se algo falhar depois, o StoredFileService apaga o arquivo no rollback
@Service
public class EnergyBillService {

    // Fatura da distribuidora: só PDF
    private static final FilePolicy BILL_POLICY = new FilePolicy(Set.of(FileTypes.PDF), DataSize.ofMegabytes(8));

    // Maior valor que cabe em NUMERIC(12, 3): o kWh calculado pelas leituras x constante pode passar disso
    private static final BigDecimal MAX_KWH = new BigDecimal("999999999.999");

    private final EnergyBillRepository repository;
    private final EnergyBillItemRepository itemRepository;
    private final EnergyConsumerUnitRepository consumerUnitRepository;
    private final EnergyGenerationPlantRepository plantRepository;
    private final EnergyBillItemTypeRepository itemTypeRepository;
    private final UserRepository userRepository;
    private final StoredFileService storedFileService;

    public EnergyBillService(EnergyBillRepository repository, EnergyBillItemRepository itemRepository, EnergyConsumerUnitRepository consumerUnitRepository, EnergyGenerationPlantRepository plantRepository, EnergyBillItemTypeRepository itemTypeRepository, UserRepository userRepository, StoredFileService storedFileService) {
        this.repository = repository;
        this.itemRepository = itemRepository;
        this.consumerUnitRepository = consumerUnitRepository;
        this.plantRepository = plantRepository;
        this.itemTypeRepository = itemTypeRepository;
        this.userRepository = userRepository;
        this.storedFileService = storedFileService;
    }

    // GET da lista de faturas (resumo com leituras e kWh compensado, sem os itens)
    @Transactional(readOnly = true)
    public List<EnergyBillSummaryResponse> findAll() {
        // kWh compensado por fatura numa única consulta, em vez de uma por linha
        Map<Integer, BigDecimal> compensatedByBill = new HashMap<>();
        itemRepository.findByItemTypeCategory(EnergyBillItemType.COMPENSATION)
                .forEach(item -> compensatedByBill.merge(item.getBill().getId(), item.getKwh(), BigDecimal::add));

        return repository.findAllByOrderByReferenceMonthDescConsumerUnitNameAsc()
                .stream()
                .map(bill -> toSummaryResponse(bill, compensatedByBill.get(bill.getId())))
                .toList();
    }

    // GET da fatura completa, com leituras e itens
    @Transactional(readOnly = true)
    public EnergyBillResponse findById(Integer billId) {
        EnergyBill bill = repository.findWithDetailsById(billId)
                .orElseThrow(() -> new ResourceNotFoundException("Não foi encontrada nenhuma fatura com o ID informado."));

        return toResponse(bill, itemRepository.findByBillIdOrderByIdAsc(billId));
    }

    // Conteúdo do PDF da fatura. O arquivo é opcional: fatura sem PDF é tratada como arquivo inexistente
    @Transactional(readOnly = true)
    public FileContent loadFile(Integer billId) {
        EnergyBill bill = findBill(billId);
        if (bill.getFile() == null) {
            throw new ResourceNotFoundException("Esta fatura não tem arquivo anexado.");
        }

        return storedFileService.load(bill.getFile());
    }

    @Transactional
    public EnergyBillResponse create(EnergyBillRequest request, MultipartFile file, UserPrincipal currentUser) {
        EnergyConsumerUnit consumerUnit = findActiveConsumerUnit(request.consumerUnitId());
        LocalDate referenceMonth = request.referenceMonth().withDayOfMonth(1);

        // 1) Validações sem gravar nada
        if (repository.existsByConsumerUnitIdAndReferenceMonth(consumerUnit.getId(), referenceMonth)) {
            throw new ConflictException("Já existe uma fatura desta UC nesta competência.");
        }
        validateReadings(request, consumerUnit, referenceMonth);
        List<EnergyBillItem> items = buildItems(request.items());
        // fillBill também valida (kWh calculado grande demais): roda antes do upload
        EnergyBill bill = new EnergyBill();
        fillBill(bill, request, consumerUnit, referenceMonth);
        boolean hasFile = hasFile(file);
        if (hasFile) {
            storedFileService.validate(file, BILL_POLICY);
        }

        User user = findUser(currentUser);

        // 2) Gravação: arquivo -> fatura -> itens
        if (hasFile) {
            bill.setFile(storedFileService.store(file, BILL_POLICY, user));
        }
        bill.setInsertedBy(user);
        repository.save(bill);

        updateSuggestedMultiplier(consumerUnit, referenceMonth, request.meterMultiplier());

        items.forEach(item -> item.setBill(bill));
        itemRepository.saveAll(items);

        return toResponse(bill, items);
    }

    // PUT: mesmas validações do POST; os itens informados substituem os anteriores e o PDF, se vier, substitui o anterior.
    // O stored_files antigo fica como está: o storage não apaga arquivos
    @Transactional
    public EnergyBillResponse update(Integer billId, EnergyBillRequest request, MultipartFile file, UserPrincipal currentUser) {
        EnergyBill bill = findBill(billId);

        EnergyConsumerUnit consumerUnit = findActiveConsumerUnit(request.consumerUnitId());
        LocalDate referenceMonth = request.referenceMonth().withDayOfMonth(1);

        // 1) Validações sem gravar nada
        if (repository.existsByConsumerUnitIdAndReferenceMonthAndIdNot(consumerUnit.getId(), referenceMonth, billId)) {
            throw new ConflictException("Já existe outra fatura desta UC nesta competência.");
        }
        validateReadings(request, consumerUnit, referenceMonth);
        List<EnergyBillItem> items = buildItems(request.items());
        // fillBill também valida (kWh calculado grande demais): roda antes do upload. A entidade só é gravada no flush
        fillBill(bill, request, consumerUnit, referenceMonth);
        boolean hasFile = hasFile(file);
        if (hasFile) {
            storedFileService.validate(file, BILL_POLICY);
        }

        User user = findUser(currentUser);

        // 2) Todas as alterações da fatura e da UC antes do DELETE dos itens: o flushAutomatically grava esses UPDATEs
        // e o clearAutomatically desanexa as entidades, que depois disso não são mais acompanhadas
        if (hasFile) {
            bill.setFile(storedFileService.store(file, BILL_POLICY, user));
        }
        bill.setUpdatedAt(OffsetDateTime.now());
        bill.setUpdatedBy(user);

        updateSuggestedMultiplier(consumerUnit, referenceMonth, request.meterMultiplier());

        // 3) Itens: apaga os antigos com DELETE em lote e só depois insere os novos, para não estourar a uq_bill_item
        itemRepository.deleteByBillId(billId);
        items.forEach(item -> item.setBill(bill));
        itemRepository.saveAll(items);

        // 4) Relê a fatura: as entidades em memória ficaram desanexadas pelo clear
        return findById(billId);
    }

    // PDF opcional: o navegador manda uma parte "file" vazia quando o campo de arquivo fica em branco, e isso é "sem arquivo"
    private boolean hasFile(MultipartFile file) {
        return file != null && !file.isEmpty();
    }

    private EnergyBill findBill(Integer billId) {
        return repository.findById(billId)
                .orElseThrow(() -> new ResourceNotFoundException("Não foi encontrada nenhuma fatura com o ID informado."));
    }

    private EnergyConsumerUnit findActiveConsumerUnit(Integer consumerUnitId) {
        EnergyConsumerUnit consumerUnit = consumerUnitRepository.findById(consumerUnitId)
                .orElseThrow(() -> new ResourceNotFoundException("Não foi encontrada nenhuma UC com o ID informado."));
        if (!consumerUnit.isActive()) {
            throw new IllegalArgumentException("A UC informada está inativa.");
        }

        return consumerUnit;
    }

    // Leituras do medidor bidirecional. As de injeção existem só quando a UC tem usina em operação na competência
    // (ativa e já inaugurada até o fim do mês): uma fatura anterior à inauguração não tinha o que injetar
    private void validateReadings(EnergyBillRequest request, EnergyConsumerUnit consumerUnit, LocalDate referenceMonth) {
        if (request.consumptionCurrentReading().compareTo(request.consumptionPreviousReading()) < 0) {
            throw new IllegalArgumentException("A leitura atual de consumo não pode ser menor que a anterior.");
        }

        boolean hasInjectionPrevious = request.injectionPreviousReading() != null;
        boolean hasInjectionCurrent = request.injectionCurrentReading() != null;
        if (hasInjectionPrevious != hasInjectionCurrent) {
            throw new IllegalArgumentException("Informe as duas leituras de injeção (anterior e atual) ou nenhuma.");
        }
        if (hasInjectionCurrent && request.injectionCurrentReading().compareTo(request.injectionPreviousReading()) < 0) {
            throw new IllegalArgumentException("A leitura atual de injeção não pode ser menor que a anterior.");
        }

        boolean requiresInjection = plantRepository.findByConsumerUnitIdAndIsActiveTrue(consumerUnit.getId())
                .stream()
                .anyMatch(plant -> plant.isOperatingIn(referenceMonth));
        if (requiresInjection && !hasInjectionCurrent) {
            throw new IllegalArgumentException("A UC tem usina em operação nesta competência: informe as leituras de injeção.");
        }
        if (!requiresInjection && hasInjectionCurrent) {
            throw new IllegalArgumentException("A UC não tem usina em operação nesta competência: não informe leituras de injeção.");
        }

        // Espelha a ck_bill_injected_requires_reading: sem leitura de injeção não existe kWh injetado
        if (!hasInjectionCurrent && request.injectedKwh() != null) {
            throw new IllegalArgumentException("Não informe kWh injetado em fatura sem leituras de injeção.");
        }
    }

    // Monta os itens (ainda sem fatura) validando cada um. O erro indica a posição do item (1, 2, ...) para o front destacar.
    // Capturar aqui é seguro: nada foi gravado ainda
    private List<EnergyBillItem> buildItems(List<EnergyBillItemRequest> requests) {
        Set<String> typeAndPlantPairs = new HashSet<>();
        List<EnergyBillItem> items = new ArrayList<>(requests.size());

        for (int i = 0; i < requests.size(); i++) {
            String position = "Item " + (i + 1) + ": ";
            try {
                items.add(buildItem(requests.get(i), typeAndPlantPairs));
            } catch (ResourceNotFoundException ex) {
                throw new ResourceNotFoundException(position + ex.getMessage());
            } catch (IllegalArgumentException ex) {
                throw new IllegalArgumentException(position + ex.getMessage(), ex);
            }
        }

        return items;
    }

    private EnergyBillItem buildItem(EnergyBillItemRequest request, Set<String> typeAndPlantPairs) {
        EnergyBillItemType itemType = itemTypeRepository.findById(request.itemTypeId())
                .orElseThrow(() -> new ResourceNotFoundException("Não foi encontrado nenhum tipo de item com o ID informado."));
        if (!itemType.isActive()) {
            throw new IllegalArgumentException("O tipo de item " + itemType.getName() + " está inativo.");
        }

        // Compensação: créditos de GD, sempre de uma usina, com kWh e valor negativo (abate a fatura).
        // A usina pode estar inativa: a fatura pode ser de um mês anterior à desativação
        EnergyGenerationPlant plant = null;
        if (EnergyBillItemType.COMPENSATION.equals(itemType.getCategory())) {
            if (request.generationPlantId() == null) {
                throw new IllegalArgumentException("Informe a usina de origem dos créditos compensados.");
            }
            if (request.kwh() == null) {
                throw new IllegalArgumentException("Informe os kWh compensados.");
            }
            if (request.amount().signum() > 0) {
                throw new IllegalArgumentException("O valor de um item de compensação deve ser zero ou negativo.");
            }
            plant = plantRepository.findById(request.generationPlantId())
                    .orElseThrow(() -> new ResourceNotFoundException("Não foi encontrada nenhuma usina com o ID informado."));
        } else if (request.generationPlantId() != null) {
            throw new IllegalArgumentException("Só itens de compensação têm usina de origem.");
        }

        // Espelha a ck_bill_item_unit_price: tarifa só faz sentido com kWh
        if (request.unitPrice() != null && request.kwh() == null) {
            throw new IllegalArgumentException("Informe os kWh do item para informar a tarifa.");
        }

        // Um item de cada tipo por fatura (e por usina, nas compensações), como na uq_bill_item
        if (!typeAndPlantPairs.add(itemType.getId() + "/" + request.generationPlantId())) {
            throw new IllegalArgumentException(plant != null
                    ? "Este tipo de item já foi informado para esta usina."
                    : "Este tipo de item já foi informado.");
        }

        EnergyBillItem item = new EnergyBillItem();
        item.setItemType(itemType);
        item.setGenerationPlant(plant);
        item.setDescription(trimToNull(request.description()));
        item.setKwh(request.kwh());
        item.setUnitPrice(request.unitPrice());
        item.setAmount(request.amount());

        return item;
    }

    // Mesmo preenchimento no POST e no PUT (leituras já validadas)
    private void fillBill(EnergyBill bill, EnergyBillRequest request, EnergyConsumerUnit consumerUnit, LocalDate referenceMonth) {
        bill.setConsumerUnit(consumerUnit);
        bill.setReferenceMonth(referenceMonth);
        bill.setDueDate(request.dueDate());
        bill.setMeterMultiplier(request.meterMultiplier());
        bill.setConsumptionPreviousReading(request.consumptionPreviousReading());
        bill.setConsumptionCurrentReading(request.consumptionCurrentReading());
        bill.setInjectionPreviousReading(request.injectionPreviousReading());
        bill.setInjectionCurrentReading(request.injectionCurrentReading());
        bill.setConsumedKwh(kwhOf(request.consumedKwh(), request.consumptionPreviousReading(), request.consumptionCurrentReading(), request.meterMultiplier()));
        bill.setInjectedKwh(kwhOf(request.injectedKwh(), request.injectionPreviousReading(), request.injectionCurrentReading(), request.meterMultiplier()));
        bill.setCreditBalanceKwh(request.creditBalanceKwh());
        bill.setTotalAmount(request.totalAmount());
        bill.setNotes(trimToNull(request.notes()));
    }

    // kWh informado tem prioridade (correção manual na troca de medidor). Sem ele, (atual - anterior) x constante;
    // sem leituras (injeção de UC sem usina), null
    private BigDecimal kwhOf(BigDecimal informed, BigDecimal previousReading, BigDecimal currentReading, BigDecimal multiplier) {
        if (informed != null) {
            return informed;
        }
        if (currentReading == null) {
            return null;
        }

        BigDecimal kwh = currentReading.subtract(previousReading).multiply(multiplier).setScale(3, RoundingMode.HALF_UP);
        if (kwh.compareTo(MAX_KWH) > 0) {
            throw new IllegalArgumentException("O kWh calculado pelas leituras é grande demais. Revise as leituras e a constante.");
        }

        return kwh;
    }

    // A constante da UC é a sugestão para a próxima fatura: só a competência mais recente da UC a atualiza
    private void updateSuggestedMultiplier(EnergyConsumerUnit consumerUnit, LocalDate referenceMonth, BigDecimal meterMultiplier) {
        if (!repository.existsByConsumerUnitIdAndReferenceMonthAfter(consumerUnit.getId(), referenceMonth)) {
            consumerUnit.setMeterMultiplier(meterMultiplier);
        }
    }

    private User findUser(UserPrincipal currentUser) {
        return userRepository.findById(currentUser.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Não foi encontrado usuário com o ID informado."));
    }

    // Campos opcionais: string em branco vira null no banco
    private String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private EnergyBillSummaryResponse toSummaryResponse(EnergyBill bill, BigDecimal compensatedKwh) {
        return new EnergyBillSummaryResponse(
                bill.getId(),
                bill.getConsumerUnit().getId(),
                bill.getConsumerUnit().getName(),
                bill.getConsumerUnit().getUnit().getName(),
                bill.getReferenceMonth(),
                bill.getDueDate(),
                bill.getMeterMultiplier(),
                bill.getConsumptionPreviousReading(),
                bill.getConsumptionCurrentReading(),
                bill.getInjectionPreviousReading(),
                bill.getInjectionCurrentReading(),
                bill.getConsumedKwh(),
                bill.getInjectedKwh(),
                compensatedKwh,
                bill.getCreditBalanceKwh(),
                bill.getTotalAmount(),
                bill.getFile() != null ? StoredFileResponse.from(bill.getFile()) : null,
                bill.getInsertedBy().getName(),
                bill.getCreatedAt(),
                bill.getUpdatedAt(),
                bill.getUpdatedBy() != null ? bill.getUpdatedBy().getName() : null
        );
    }

    private EnergyBillResponse toResponse(EnergyBill bill, List<EnergyBillItem> items) {
        return new EnergyBillResponse(
                bill.getId(),
                bill.getConsumerUnit().getId(),
                bill.getConsumerUnit().getName(),
                bill.getConsumerUnit().getUnit().getName(),
                bill.getReferenceMonth(),
                bill.getDueDate(),
                bill.getMeterMultiplier(),
                bill.getConsumptionPreviousReading(),
                bill.getConsumptionCurrentReading(),
                bill.getInjectionPreviousReading(),
                bill.getInjectionCurrentReading(),
                bill.getConsumedKwh(),
                bill.getInjectedKwh(),
                bill.getCreditBalanceKwh(),
                bill.getTotalAmount(),
                bill.getFile() != null ? StoredFileResponse.from(bill.getFile()) : null,
                bill.getNotes(),
                items.stream().map(this::toItemResponse).toList(),
                bill.getInsertedBy().getName(),
                bill.getCreatedAt(),
                bill.getUpdatedAt(),
                bill.getUpdatedBy() != null ? bill.getUpdatedBy().getName() : null
        );
    }

    private EnergyBillItemResponse toItemResponse(EnergyBillItem item) {
        EnergyGenerationPlant plant = item.getGenerationPlant();

        return new EnergyBillItemResponse(
                item.getId(),
                item.getItemType().getId(),
                item.getItemType().getName(),
                item.getItemType().getCategory(),
                item.getItemType().isCountsInTotal(),
                plant != null ? plant.getId() : null,
                plant != null ? plant.getName() : null,
                item.getDescription(),
                item.getKwh(),
                item.getUnitPrice(),
                item.getAmount()
        );
    }
}
