package com.joao_v_marques.dashboard_esg.energy.consumer_unit;

import com.joao_v_marques.dashboard_esg.energy.consumer_unit.dto.EnergyConsumerUnitRequest;
import com.joao_v_marques.dashboard_esg.energy.consumer_unit.dto.EnergyConsumerUnitResponse;
import com.joao_v_marques.dashboard_esg.shared.exceptions.ConflictException;
import com.joao_v_marques.dashboard_esg.shared.exceptions.ResourceNotFoundException;
import com.joao_v_marques.dashboard_esg.shared.units.Unit;
import com.joao_v_marques.dashboard_esg.shared.units.UnitRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;

@Service
public class EnergyConsumerUnitService {

    private final EnergyConsumerUnitRepository repository;
    private final UnitRepository unitRepository;

    public EnergyConsumerUnitService(EnergyConsumerUnitRepository repository, UnitRepository unitRepository) {
        this.repository = repository;
        this.unitRepository = unitRepository;
    }

    // GET de todas as UCs cadastradas
    @Transactional(readOnly = true)
    public List<EnergyConsumerUnitResponse> findAll() {
        return repository.findAllByOrderByNameAsc()
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional
    public EnergyConsumerUnitResponse create(EnergyConsumerUnitRequest request) {
        String name = request.name().trim();
        String installationNumber = trimToNull(request.installationNumber());

        // Validação de duplicidade (colunas UNIQUE). O nº da instalação é opcional: só checa quando vier preenchido
        if (repository.existsByNameIgnoreCase(name)) {
            throw new ConflictException("Já existe uma UC cadastrada com este nome.");
        }
        if (installationNumber != null && repository.existsByInstallationNumberIgnoreCase(installationNumber)) {
            throw new ConflictException("Já existe uma UC cadastrada com este nº de instalação.");
        }

        EnergyConsumerUnit consumerUnit = new EnergyConsumerUnit();
        fillEntity(consumerUnit, request, name, installationNumber);

        return toResponse(repository.save(consumerUnit));
    }

    @Transactional
    public EnergyConsumerUnitResponse update(Integer consumerUnitId, EnergyConsumerUnitRequest request) {
        String name = request.name().trim();
        String installationNumber = trimToNull(request.installationNumber());

        EnergyConsumerUnit consumerUnit = findConsumerUnit(consumerUnitId);

        // Validações que a DTO não cobre
        if (!consumerUnit.isActive()) {
            throw new IllegalArgumentException("Não é possível editar uma UC inativa.");
        }
        if (repository.existsByNameIgnoreCaseAndIdNot(name, consumerUnitId)) {
            throw new ConflictException("Já existe outra UC cadastrada com este nome.");
        }
        if (installationNumber != null && repository.existsByInstallationNumberIgnoreCaseAndIdNot(installationNumber, consumerUnitId)) {
            throw new ConflictException("Já existe outra UC cadastrada com este nº de instalação.");
        }

        fillEntity(consumerUnit, request, name, installationNumber);

        return toResponse(consumerUnit);
    }

    @Transactional
    public EnergyConsumerUnitResponse deactivate(Integer consumerUnitId) {
        EnergyConsumerUnit consumerUnit = findConsumerUnit(consumerUnitId);

        if (!consumerUnit.isActive()) {
            throw new IllegalArgumentException("Esta UC já está inativa.");
        }

        consumerUnit.setActive(false);

        return toResponse(consumerUnit);
    }

    @Transactional
    public EnergyConsumerUnitResponse reactivate(Integer consumerUnitId) {
        EnergyConsumerUnit consumerUnit = findConsumerUnit(consumerUnitId);

        if (consumerUnit.isActive()) {
            throw new IllegalArgumentException("Esta UC já está ativa.");
        }

        consumerUnit.setActive(true);

        return toResponse(consumerUnit);
    }

    // Mesmo preenchimento no POST e no PUT; a unidade precisa existir
    private void fillEntity(EnergyConsumerUnit consumerUnit, EnergyConsumerUnitRequest request, String name, String installationNumber) {
        Unit unit = unitRepository.findById(request.unitId())
                .orElseThrow(() -> new ResourceNotFoundException("Não foi encontrada nenhuma unidade com o ID informado."));

        consumerUnit.setUnit(unit);
        consumerUnit.setName(name);
        consumerUnit.setInstallationNumber(installationNumber);
        consumerUnit.setDistributorName(trimToNull(request.distributorName()));
        consumerUnit.setConnectionType(request.connectionType());
        consumerUnit.setMeterMultiplier(request.meterMultiplier());
    }

    private EnergyConsumerUnit findConsumerUnit(Integer consumerUnitId) {
        return repository.findById(consumerUnitId)
                .orElseThrow(() -> new ResourceNotFoundException("Não foi encontrada nenhuma UC com o ID fornecido."));
    }

    // Campos opcionais: string em branco vira null no banco
    private String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private EnergyConsumerUnitResponse toResponse(EnergyConsumerUnit consumerUnit) {
        return new EnergyConsumerUnitResponse(
                consumerUnit.getId(),
                consumerUnit.getUnit().getId(),
                consumerUnit.getUnit().getName(),
                consumerUnit.getName(),
                consumerUnit.getInstallationNumber(),
                consumerUnit.getDistributorName(),
                consumerUnit.getConnectionType(),
                consumerUnit.getMeterMultiplier(),
                consumerUnit.isActive()
        );
    }
}
