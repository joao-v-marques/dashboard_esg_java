package com.joao_v_marques.dashboard_esg.energy.credit_allocation;

import com.joao_v_marques.dashboard_esg.energy.consumer_unit.EnergyConsumerUnit;
import com.joao_v_marques.dashboard_esg.energy.consumer_unit.EnergyConsumerUnitRepository;
import com.joao_v_marques.dashboard_esg.energy.credit_allocation.dto.CreditAllocationBeneficiaryRequest;
import com.joao_v_marques.dashboard_esg.energy.credit_allocation.dto.CreditAllocationRequest;
import com.joao_v_marques.dashboard_esg.energy.credit_allocation.dto.CreditAllocationResponse;
import com.joao_v_marques.dashboard_esg.energy.generation_plant.EnergyGenerationPlant;
import com.joao_v_marques.dashboard_esg.energy.generation_plant.EnergyGenerationPlantRepository;
import com.joao_v_marques.dashboard_esg.shared.exceptions.ResourceNotFoundException;
import com.joao_v_marques.dashboard_esg.shared.security.UserPrincipal;
import com.joao_v_marques.dashboard_esg.users.user.User;
import com.joao_v_marques.dashboard_esg.users.user.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Service
public class EnergyCreditAllocationService {

    private static final BigDecimal ONE_HUNDRED = BigDecimal.valueOf(100);

    private final EnergyCreditAllocationRepository repository;
    private final EnergyGenerationPlantRepository plantRepository;
    private final EnergyConsumerUnitRepository consumerUnitRepository;
    private final UserRepository userRepository;

    public EnergyCreditAllocationService(EnergyCreditAllocationRepository repository, EnergyGenerationPlantRepository plantRepository, EnergyConsumerUnitRepository consumerUnitRepository, UserRepository userRepository) {
        this.repository = repository;
        this.plantRepository = plantRepository;
        this.consumerUnitRepository = consumerUnitRepository;
        this.userRepository = userRepository;
    }

    // GET do histórico de rateios de uma usina (vigente e encerrados)
    @Transactional(readOnly = true)
    public List<CreditAllocationResponse> findAllByPlant(Integer plantId) {
        if (!plantRepository.existsById(plantId)) {
            throw new ResourceNotFoundException("Não foi encontrada nenhuma usina com o ID informado.");
        }

        return repository.findByGenerationPlantIdOrderByValidFromDescBeneficiaryConsumerUnitNameAsc(plantId)
                .stream()
                .map(this::toResponse)
                .toList();
    }

    // Função POST de um rateio novo: as linhas vigentes são encerradas na véspera do validFrom e mantidas como histórico.
    // Nada é apagado, assim os créditos de meses passados continuam explicados pelo rateio da época
    @Transactional
    public List<CreditAllocationResponse> create(Integer plantId, CreditAllocationRequest request, UserPrincipal currentUser) {
        EnergyGenerationPlant plant = plantRepository.findById(plantId)
                .orElseThrow(() -> new ResourceNotFoundException("Não foi encontrada nenhuma usina com o ID informado."));
        if (!plant.isActive()) {
            throw new IllegalArgumentException("Não é possível cadastrar rateio para uma usina inativa.");
        }

        List<EnergyCreditAllocation> created = buildAllocations(request.beneficiaries());

        // Todas as linhas vigentes têm o mesmo validFrom (entraram juntas): o novo precisa ser posterior para o
        // encerramento (validFrom - 1 dia) não ficar antes do início do rateio encerrado
        LocalDate validFrom = request.validFrom();
        List<EnergyCreditAllocation> current = repository.findByGenerationPlantIdAndValidUntilIsNull(plantId);
        for (EnergyCreditAllocation allocation : current) {
            if (!validFrom.isAfter(allocation.getValidFrom())) {
                throw new IllegalArgumentException("O início do novo rateio deve ser posterior ao início do rateio vigente.");
            }
        }

        User user = findUser(currentUser);

        // O rateio encerrado fica como histórico; quem cadastrou o novo fica registrado como última alteração
        LocalDate previousUntil = validFrom.minusDays(1);
        OffsetDateTime now = OffsetDateTime.now();
        for (EnergyCreditAllocation allocation : current) {
            allocation.setValidUntil(previousUntil);
            allocation.setUpdatedAt(now);
            allocation.setUpdatedBy(user);
        }

        String notes = trimToNull(request.notes());
        for (EnergyCreditAllocation allocation : created) {
            allocation.setGenerationPlant(plant);
            allocation.setValidFrom(validFrom);
            allocation.setNotes(notes);
            allocation.setInsertedBy(user);
        }
        repository.saveAll(created);

        return created.stream().map(this::toResponse).toList();
    }

    // Monta as linhas do rateio (ainda sem usina, vigência e usuário) validando as beneficiárias: sem repetição,
    // existentes e ativas, e soma dos percentuais até 100% (a V6 deixa essa soma para a aplicação)
    private List<EnergyCreditAllocation> buildAllocations(List<CreditAllocationBeneficiaryRequest> requests) {
        Set<Integer> seen = new HashSet<>();
        BigDecimal total = BigDecimal.ZERO;
        List<EnergyCreditAllocation> allocations = new ArrayList<>(requests.size());

        for (CreditAllocationBeneficiaryRequest beneficiary : requests) {
            if (!seen.add(beneficiary.consumerUnitId())) {
                throw new IllegalArgumentException("A mesma UC beneficiária foi informada mais de uma vez.");
            }

            EnergyConsumerUnit consumerUnit = consumerUnitRepository.findById(beneficiary.consumerUnitId())
                    .orElseThrow(() -> new ResourceNotFoundException("Não foi encontrada nenhuma UC beneficiária com o ID informado."));
            if (!consumerUnit.isActive()) {
                throw new IllegalArgumentException("A UC beneficiária " + consumerUnit.getName() + " está inativa.");
            }

            total = total.add(beneficiary.percentage());

            EnergyCreditAllocation allocation = new EnergyCreditAllocation();
            allocation.setBeneficiaryConsumerUnit(consumerUnit);
            allocation.setPercentage(beneficiary.percentage());
            allocations.add(allocation);
        }

        if (total.compareTo(ONE_HUNDRED) > 0) {
            throw new IllegalArgumentException("A soma dos percentuais do rateio não pode passar de 100%.");
        }

        return allocations;
    }

    private User findUser(UserPrincipal currentUser) {
        return userRepository.findById(currentUser.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Não foi encontrado usuário com o ID informado."));
    }

    // Observação é opcional: texto em branco vira null
    private String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private CreditAllocationResponse toResponse(EnergyCreditAllocation allocation) {
        return new CreditAllocationResponse(
                allocation.getId(),
                // getId() de um proxy lazy não dispara consulta
                allocation.getGenerationPlant().getId(),
                allocation.getBeneficiaryConsumerUnit().getId(),
                allocation.getBeneficiaryConsumerUnit().getName(),
                allocation.getPercentage(),
                allocation.getValidFrom(),
                allocation.getValidUntil(),
                allocation.getValidUntil() == null,
                allocation.getNotes(),
                allocation.getInsertedBy().getName(),
                allocation.getCreatedAt(),
                allocation.getUpdatedAt(),
                allocation.getUpdatedBy() != null ? allocation.getUpdatedBy().getName() : null
        );
    }
}
