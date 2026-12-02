package com.joao_v_marques.dashboard_esg.energy.generation_plant;

import com.joao_v_marques.dashboard_esg.energy.consumer_unit.EnergyConsumerUnit;
import com.joao_v_marques.dashboard_esg.energy.consumer_unit.EnergyConsumerUnitRepository;
import com.joao_v_marques.dashboard_esg.energy.energy_source_type.EnergySourceType;
import com.joao_v_marques.dashboard_esg.energy.energy_source_type.EnergySourceTypeRepository;
import com.joao_v_marques.dashboard_esg.energy.generation_plant.dto.EnergyGenerationPlantRequest;
import com.joao_v_marques.dashboard_esg.energy.generation_plant.dto.EnergyGenerationPlantResponse;
import com.joao_v_marques.dashboard_esg.shared.exceptions.ConflictException;
import com.joao_v_marques.dashboard_esg.shared.exceptions.ResourceNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class EnergyGenerationPlantService {

    private final EnergyGenerationPlantRepository repository;
    private final EnergyConsumerUnitRepository consumerUnitRepository;
    private final EnergySourceTypeRepository sourceTypeRepository;

    public EnergyGenerationPlantService(EnergyGenerationPlantRepository repository, EnergyConsumerUnitRepository consumerUnitRepository, EnergySourceTypeRepository sourceTypeRepository) {
        this.repository = repository;
        this.consumerUnitRepository = consumerUnitRepository;
        this.sourceTypeRepository = sourceTypeRepository;
    }

    // GET de todas as usinas cadastradas
    @Transactional(readOnly = true)
    public List<EnergyGenerationPlantResponse> findAll() {
        return repository.findAllByOrderByNameAsc()
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional
    public EnergyGenerationPlantResponse create(EnergyGenerationPlantRequest request) {
        String name = request.name().trim();
        String code = request.code().trim().toUpperCase();

        // Validação de duplicidade (colunas UNIQUE)
        if (repository.existsByNameIgnoreCase(name)) {
            throw new ConflictException("Já existe uma usina cadastrada com este nome.");
        }
        if (repository.existsByCodeIgnoreCase(code)) {
            throw new ConflictException("Já existe uma usina cadastrada com este código.");
        }

        EnergyGenerationPlant plant = new EnergyGenerationPlant();
        fillEntity(plant, request, name, code);

        return toResponse(repository.save(plant));
    }

    @Transactional
    public EnergyGenerationPlantResponse update(Integer plantId, EnergyGenerationPlantRequest request) {
        String name = request.name().trim();
        String code = request.code().trim().toUpperCase();

        EnergyGenerationPlant plant = findPlant(plantId);

        // Validações que a DTO não cobre
        if (!plant.isActive()) {
            throw new IllegalArgumentException("Não é possível editar uma usina inativa.");
        }
        if (repository.existsByNameIgnoreCaseAndIdNot(name, plantId)) {
            throw new ConflictException("Já existe outra usina cadastrada com este nome.");
        }
        if (repository.existsByCodeIgnoreCaseAndIdNot(code, plantId)) {
            throw new ConflictException("Já existe outra usina cadastrada com este código.");
        }

        fillEntity(plant, request, name, code);

        return toResponse(plant);
    }

    @Transactional
    public EnergyGenerationPlantResponse deactivate(Integer plantId) {
        EnergyGenerationPlant plant = findPlant(plantId);

        if (!plant.isActive()) {
            throw new IllegalArgumentException("Esta usina já está inativa.");
        }

        plant.setActive(false);

        return toResponse(plant);
    }

    @Transactional
    public EnergyGenerationPlantResponse reactivate(Integer plantId) {
        EnergyGenerationPlant plant = findPlant(plantId);

        if (plant.isActive()) {
            throw new IllegalArgumentException("Esta usina já está ativa.");
        }
        // Mesma regra do cadastro: usina ativa só em UC e fonte ativas
        if (!plant.getConsumerUnit().isActive()) {
            throw new IllegalArgumentException("A UC da usina está inativa.");
        }
        if (!plant.getSourceType().isActive()) {
            throw new IllegalArgumentException("A fonte de energia da usina está inativa.");
        }

        plant.setActive(true);

        return toResponse(plant);
    }

    // Mesmo preenchimento no POST e no PUT: UC e fonte precisam existir e estar ativas
    private void fillEntity(EnergyGenerationPlant plant, EnergyGenerationPlantRequest request, String name, String code) {
        EnergyConsumerUnit consumerUnit = consumerUnitRepository.findById(request.consumerUnitId())
                .orElseThrow(() -> new ResourceNotFoundException("Não foi encontrada nenhuma UC com o ID informado."));
        if (!consumerUnit.isActive()) {
            throw new IllegalArgumentException("A UC informada está inativa.");
        }

        EnergySourceType sourceType = sourceTypeRepository.findById(request.sourceTypeId())
                .orElseThrow(() -> new ResourceNotFoundException("Não foi encontrada nenhuma fonte de energia com o ID informado."));
        if (!sourceType.isActive()) {
            throw new IllegalArgumentException("A fonte de energia informada está inativa.");
        }

        plant.setName(name);
        plant.setCode(code);
        plant.setConsumerUnit(consumerUnit);
        plant.setSourceType(sourceType);
        plant.setInstalledCapacityKwp(request.installedCapacityKwp());
        plant.setCommissioningDate(request.commissioningDate());
    }

    private EnergyGenerationPlant findPlant(Integer plantId) {
        return repository.findById(plantId)
                .orElseThrow(() -> new ResourceNotFoundException("Não foi encontrada nenhuma usina com o ID fornecido."));
    }

    private EnergyGenerationPlantResponse toResponse(EnergyGenerationPlant plant) {
        return new EnergyGenerationPlantResponse(
                plant.getId(),
                plant.getName(),
                plant.getCode(),
                plant.getConsumerUnit().getId(),
                plant.getConsumerUnit().getName(),
                plant.getSourceType().getId(),
                plant.getSourceType().getName(),
                plant.getSourceType().isRenewable(),
                plant.getInstalledCapacityKwp(),
                plant.getCommissioningDate(),
                plant.isActive()
        );
    }
}
