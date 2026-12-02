package com.joao_v_marques.dashboard_esg.energy.credit_allocation;

import com.joao_v_marques.dashboard_esg.energy.credit_allocation.dto.CreditAllocationRequest;
import com.joao_v_marques.dashboard_esg.energy.credit_allocation.dto.CreditAllocationResponse;
import com.joao_v_marques.dashboard_esg.shared.security.UserPrincipal;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.List;

@RestController
@RequestMapping("/api/energy-generation-plants/{plantId}/credit-allocations")
public class EnergyCreditAllocationController {

    private final EnergyCreditAllocationService service;

    public EnergyCreditAllocationController(EnergyCreditAllocationService service) {
        this.service = service;
    }

    // GET do histórico de rateios da usina, vigência mais recente primeiro
    @GetMapping
    public List<CreditAllocationResponse> findAllByPlant(@PathVariable Integer plantId) {
        return service.findAllByPlant(plantId);
    }

    // POST de um rateio novo: devolve as linhas criadas (uma por UC beneficiária)
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<List<CreditAllocationResponse>> create(
            @PathVariable Integer plantId,
            @Valid @RequestBody CreditAllocationRequest request,
            @AuthenticationPrincipal UserPrincipal currentUser
    ) {
        List<CreditAllocationResponse> created = service.create(plantId, request, currentUser);

        // Não há GET por linha: o rateio criado é lido no histórico da própria usina
        URI location = ServletUriComponentsBuilder.fromCurrentRequest().build().toUri();

        return ResponseEntity.created(location).body(created);
    }
}
