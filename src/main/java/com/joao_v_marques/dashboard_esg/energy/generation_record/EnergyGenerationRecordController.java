package com.joao_v_marques.dashboard_esg.energy.generation_record;

import com.joao_v_marques.dashboard_esg.energy.generation_record.dto.EnergyGenerationRecordRequest;
import com.joao_v_marques.dashboard_esg.energy.generation_record.dto.EnergyGenerationRecordResponse;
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
@RequestMapping("/api/energy-generation-records")
public class EnergyGenerationRecordController {

    private final EnergyGenerationRecordService service;

    public EnergyGenerationRecordController(EnergyGenerationRecordService service) {
        this.service = service;
    }

    // GET de todas as leituras de geração bruta (inversor)
    @GetMapping
    public List<EnergyGenerationRecordResponse> findAll() {
        return service.findAll();
    }

    // POST de uma nova leitura de geração bruta
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<EnergyGenerationRecordResponse> create(@Valid @RequestBody EnergyGenerationRecordRequest request, @AuthenticationPrincipal UserPrincipal currentUser) {
        EnergyGenerationRecordResponse created = service.create(request, currentUser);

        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(created.id())
                .toUri();

        return ResponseEntity.created(location).body(created);
    }

    // PUT de uma leitura de geração bruta já existente
    @PutMapping(value = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<EnergyGenerationRecordResponse> update(@PathVariable Integer id, @Valid @RequestBody EnergyGenerationRecordRequest request, @AuthenticationPrincipal UserPrincipal currentUser) {
        return ResponseEntity.ok(service.update(id, request, currentUser));
    }
}
