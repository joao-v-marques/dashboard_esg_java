package com.joao_v_marques.dashboard_esg.energy.energy_source_type;

import com.joao_v_marques.dashboard_esg.energy.energy_source_type.dto.EnergySourceTypeRequest;
import com.joao_v_marques.dashboard_esg.energy.energy_source_type.dto.EnergySourceTypeResponse;
import com.joao_v_marques.dashboard_esg.shared.exceptions.ConflictException;
import com.joao_v_marques.dashboard_esg.shared.exceptions.ResourceNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class EnergySourceTypeService {

    private final EnergySourceTypeRepository repository;

    public EnergySourceTypeService(EnergySourceTypeRepository repository) {
        this.repository = repository;
    }

    // GET de todas as fontes de energia cadastradas
    @Transactional(readOnly = true)
    public List<EnergySourceTypeResponse> findAll() {
        return repository.findAllByOrderByNameAsc()
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional
    public EnergySourceTypeResponse create(EnergySourceTypeRequest request) {
        String name = request.name().trim();
        String code = request.code().trim().toUpperCase();

        // Validação de duplicidade (colunas UNIQUE)
        if (repository.existsByNameIgnoreCase(name)) {
            throw new ConflictException("Já existe uma fonte de energia cadastrada com este nome.");
        }
        if (repository.existsByCodeIgnoreCase(code)) {
            throw new ConflictException("Já existe uma fonte de energia cadastrada com este código.");
        }

        // Montar entidade com base na dto
        EnergySourceType sourceType = new EnergySourceType();
        sourceType.setName(name);
        sourceType.setCode(code);
        sourceType.setRenewable(request.isRenewable());

        return toResponse(repository.save(sourceType));
    }

    @Transactional
    public EnergySourceTypeResponse update(Integer sourceTypeId, EnergySourceTypeRequest request) {
        String name = request.name().trim();
        String code = request.code().trim().toUpperCase();

        EnergySourceType sourceType = findSourceType(sourceTypeId);

        // Validações que a DTO não cobre
        if (!sourceType.isActive()) {
            throw new IllegalArgumentException("Não é possível editar uma fonte de energia inativa.");
        }
        if (repository.existsByNameIgnoreCaseAndIdNot(name, sourceTypeId)) {
            throw new ConflictException("Já existe outra fonte de energia cadastrada com este nome.");
        }
        if (repository.existsByCodeIgnoreCaseAndIdNot(code, sourceTypeId)) {
            throw new ConflictException("Já existe outra fonte de energia cadastrada com este código.");
        }

        // Atualizar a entidade já existente
        sourceType.setName(name);
        sourceType.setCode(code);
        sourceType.setRenewable(request.isRenewable());

        return toResponse(sourceType);
    }

    @Transactional
    public EnergySourceTypeResponse deactivate(Integer sourceTypeId) {
        EnergySourceType sourceType = findSourceType(sourceTypeId);

        if (!sourceType.isActive()) {
            throw new IllegalArgumentException("Esta fonte de energia já está inativa.");
        }

        sourceType.setActive(false);

        return toResponse(sourceType);
    }

    @Transactional
    public EnergySourceTypeResponse reactivate(Integer sourceTypeId) {
        EnergySourceType sourceType = findSourceType(sourceTypeId);

        if (sourceType.isActive()) {
            throw new IllegalArgumentException("Esta fonte de energia já está ativa.");
        }

        sourceType.setActive(true);

        return toResponse(sourceType);
    }

    private EnergySourceType findSourceType(Integer sourceTypeId) {
        return repository.findById(sourceTypeId)
                .orElseThrow(() -> new ResourceNotFoundException("Não foi encontrada nenhuma fonte de energia com o ID fornecido."));
    }

    private EnergySourceTypeResponse toResponse(EnergySourceType sourceType) {
        return new EnergySourceTypeResponse(
                sourceType.getId(),
                sourceType.getName(),
                sourceType.getCode(),
                sourceType.isRenewable(),
                sourceType.isActive()
        );
    }
}
