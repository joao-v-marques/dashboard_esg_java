package com.joao_v_marques.dashboard_esg.energy.energy_bill_item_type;

import com.joao_v_marques.dashboard_esg.energy.energy_bill.EnergyBillItemRepository;
import com.joao_v_marques.dashboard_esg.energy.energy_bill_item_type.dto.EnergyBillItemTypeRequest;
import com.joao_v_marques.dashboard_esg.energy.energy_bill_item_type.dto.EnergyBillItemTypeResponse;
import com.joao_v_marques.dashboard_esg.shared.exceptions.ConflictException;
import com.joao_v_marques.dashboard_esg.shared.exceptions.ResourceNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class EnergyBillItemTypeService {

    private final EnergyBillItemTypeRepository repository;
    private final EnergyBillItemRepository billItemRepository;

    public EnergyBillItemTypeService(EnergyBillItemTypeRepository repository, EnergyBillItemRepository billItemRepository) {
        this.repository = repository;
        this.billItemRepository = billItemRepository;
    }

    // GET de todos os tipos de item de fatura cadastrados
    @Transactional(readOnly = true)
    public List<EnergyBillItemTypeResponse> findAll() {
        return repository.findAllByOrderByNameAsc()
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional
    public EnergyBillItemTypeResponse create(EnergyBillItemTypeRequest request) {
        String name = request.name().trim();
        String code = request.code().trim().toUpperCase();

        // Validação de duplicidade (colunas UNIQUE)
        if (repository.existsByNameIgnoreCase(name)) {
            throw new ConflictException("Já existe um tipo de item cadastrado com este nome.");
        }
        if (repository.existsByCodeIgnoreCase(code)) {
            throw new ConflictException("Já existe um tipo de item cadastrado com este código.");
        }

        // Montar entidade com base na dto
        EnergyBillItemType itemType = new EnergyBillItemType();
        itemType.setName(name);
        itemType.setCode(code);
        itemType.setCategory(request.category());
        itemType.setCountsInTotal(request.countsInTotal());

        return toResponse(repository.save(itemType));
    }

    @Transactional
    public EnergyBillItemTypeResponse update(Integer itemTypeId, EnergyBillItemTypeRequest request) {
        String name = request.name().trim();
        String code = request.code().trim().toUpperCase();

        EnergyBillItemType itemType = findItemType(itemTypeId);

        // Validações que a DTO não cobre
        if (!itemType.isActive()) {
            throw new IllegalArgumentException("Não é possível editar um tipo de item inativo.");
        }
        if (repository.existsByNameIgnoreCaseAndIdNot(name, itemTypeId)) {
            throw new ConflictException("Já existe outro tipo de item cadastrado com este nome.");
        }
        if (repository.existsByCodeIgnoreCaseAndIdNot(code, itemTypeId)) {
            throw new ConflictException("Já existe outro tipo de item cadastrado com este código.");
        }
        // A categoria define as regras dos itens já lançados (compensação exige usina) e entra no dashboard:
        // mudar depois de usada deixaria faturas antigas fora da regra
        if (!itemType.getCategory().equals(request.category()) && billItemRepository.existsByItemTypeId(itemTypeId)) {
            throw new IllegalArgumentException("Não é possível mudar a categoria de um tipo de item já usado em faturas.");
        }

        // Atualizar a entidade já existente
        itemType.setName(name);
        itemType.setCode(code);
        itemType.setCategory(request.category());
        itemType.setCountsInTotal(request.countsInTotal());

        return toResponse(itemType);
    }

    @Transactional
    public EnergyBillItemTypeResponse deactivate(Integer itemTypeId) {
        EnergyBillItemType itemType = findItemType(itemTypeId);

        if (!itemType.isActive()) {
            throw new IllegalArgumentException("Este tipo de item já está inativo.");
        }

        itemType.setActive(false);

        return toResponse(itemType);
    }

    @Transactional
    public EnergyBillItemTypeResponse reactivate(Integer itemTypeId) {
        EnergyBillItemType itemType = findItemType(itemTypeId);

        if (itemType.isActive()) {
            throw new IllegalArgumentException("Este tipo de item já está ativo.");
        }

        itemType.setActive(true);

        return toResponse(itemType);
    }

    private EnergyBillItemType findItemType(Integer itemTypeId) {
        return repository.findById(itemTypeId)
                .orElseThrow(() -> new ResourceNotFoundException("Não foi encontrado nenhum tipo de item com o ID fornecido."));
    }

    private EnergyBillItemTypeResponse toResponse(EnergyBillItemType itemType) {
        return new EnergyBillItemTypeResponse(
                itemType.getId(),
                itemType.getName(),
                itemType.getCode(),
                itemType.getCategory(),
                itemType.isCountsInTotal(),
                itemType.isActive()
        );
    }
}
