package com.joao_v_marques.dashboard_esg.energy.generation_record;

import com.joao_v_marques.dashboard_esg.energy.generation_plant.EnergyGenerationPlant;
import com.joao_v_marques.dashboard_esg.energy.generation_plant.EnergyGenerationPlantRepository;
import com.joao_v_marques.dashboard_esg.energy.generation_record.dto.EnergyGenerationRecordRequest;
import com.joao_v_marques.dashboard_esg.energy.generation_record.dto.EnergyGenerationRecordResponse;
import com.joao_v_marques.dashboard_esg.shared.exceptions.ConflictException;
import com.joao_v_marques.dashboard_esg.shared.exceptions.ResourceNotFoundException;
import com.joao_v_marques.dashboard_esg.shared.security.UserPrincipal;
import com.joao_v_marques.dashboard_esg.users.user.User;
import com.joao_v_marques.dashboard_esg.users.user.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

@Service
public class EnergyGenerationRecordService {

    private final EnergyGenerationRecordRepository repository;
    private final EnergyGenerationPlantRepository plantRepository;
    private final UserRepository userRepository;

    public EnergyGenerationRecordService(EnergyGenerationRecordRepository repository, EnergyGenerationPlantRepository plantRepository, UserRepository userRepository) {
        this.repository = repository;
        this.plantRepository = plantRepository;
        this.userRepository = userRepository;
    }

    // GET de todas as leituras de geração bruta
    @Transactional(readOnly = true)
    public List<EnergyGenerationRecordResponse> findAll() {
        return repository.findAllByOrderByReferenceMonthDescGenerationPlantNameAsc()
                .stream()
                .map(this::toResponse)
                .toList();
    }

    @Transactional
    public EnergyGenerationRecordResponse create(EnergyGenerationRecordRequest request, UserPrincipal currentUser) {
        LocalDate referenceMonth = request.referenceMonth().withDayOfMonth(1);
        EnergyGenerationPlant plant = findActivePlant(request.generationPlantId(), referenceMonth);

        if (repository.existsByGenerationPlantIdAndReferenceMonth(plant.getId(), referenceMonth)) {
            throw new ConflictException("Já existe leitura de geração desta usina nesta competência.");
        }

        User insertedBy = findUser(currentUser);

        EnergyGenerationRecord record = new EnergyGenerationRecord();
        record.setGenerationPlant(plant);
        record.setReferenceMonth(referenceMonth);
        record.setGrossGenerationKwh(request.grossGenerationKwh());
        record.setNotes(trimToNull(request.notes()));
        record.setInsertedBy(insertedBy);

        return toResponse(repository.save(record));
    }

    @Transactional
    public EnergyGenerationRecordResponse update(Integer recordId, EnergyGenerationRecordRequest request, UserPrincipal currentUser) {
        EnergyGenerationRecord record = repository.findById(recordId)
                .orElseThrow(() -> new ResourceNotFoundException("Não foi encontrada nenhuma leitura de geração com o ID informado."));

        LocalDate referenceMonth = request.referenceMonth().withDayOfMonth(1);
        EnergyGenerationPlant plant = findActivePlant(request.generationPlantId(), referenceMonth);

        if (repository.existsByGenerationPlantIdAndReferenceMonthAndIdNot(plant.getId(), referenceMonth, recordId)) {
            throw new ConflictException("Já existe outra leitura de geração desta usina nesta competência.");
        }

        User updatedBy = findUser(currentUser);

        record.setGenerationPlant(plant);
        record.setReferenceMonth(referenceMonth);
        record.setGrossGenerationKwh(request.grossGenerationKwh());
        record.setNotes(trimToNull(request.notes()));
        record.setUpdatedAt(OffsetDateTime.now());
        record.setUpdatedBy(updatedBy);

        return toResponse(record);
    }

    // Usina ativa e já inaugurada na competência: antes da inauguração não existe geração, e o dashboard
    // mostraria a leitura do inversor na frente de tudo
    private EnergyGenerationPlant findActivePlant(Integer plantId, LocalDate referenceMonth) {
        EnergyGenerationPlant plant = plantRepository.findById(plantId)
                .orElseThrow(() -> new ResourceNotFoundException("Não foi encontrada nenhuma usina com o ID informado."));
        if (!plant.isActive()) {
            throw new IllegalArgumentException("A usina informada está inativa.");
        }
        if (!plant.isOperatingIn(referenceMonth)) {
            throw new IllegalArgumentException("A usina ainda não estava em operação nesta competência.");
        }

        return plant;
    }

    private User findUser(UserPrincipal currentUser) {
        return userRepository.findById(currentUser.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Não foi encontrado usuário com o ID informado."));
    }

    // Observação é opcional: texto em branco vira null
    private String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private EnergyGenerationRecordResponse toResponse(EnergyGenerationRecord record) {
        return new EnergyGenerationRecordResponse(
                record.getId(),
                record.getGenerationPlant().getId(),
                record.getGenerationPlant().getName(),
                record.getReferenceMonth(),
                record.getGrossGenerationKwh(),
                record.getNotes(),
                record.getInsertedBy().getName(),
                record.getCreatedAt(),
                record.getUpdatedAt(),
                record.getUpdatedBy() != null ? record.getUpdatedBy().getName() : null
        );
    }
}
