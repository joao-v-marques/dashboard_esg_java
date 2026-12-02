package com.joao_v_marques.dashboard_esg.energy.generation_plant;

import com.joao_v_marques.dashboard_esg.energy.generation_plant.dto.EnergyGenerationPlantRequest;
import com.joao_v_marques.dashboard_esg.energy.generation_plant.dto.EnergyGenerationPlantResponse;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.List;

@RestController
@RequestMapping("/api/energy-generation-plants")
public class EnergyGenerationPlantController {

    private final EnergyGenerationPlantService service;

    public EnergyGenerationPlantController(EnergyGenerationPlantService service) {
        this.service = service;
    }

    // GET de todas as usinas cadastradas no sistema
    @GetMapping
    public List<EnergyGenerationPlantResponse> findAll() {
        return service.findAll();
    }

    // POST de uma nova usina
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<EnergyGenerationPlantResponse> create(@Valid @RequestBody EnergyGenerationPlantRequest request) {
        EnergyGenerationPlantResponse created = service.create(request);

        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(created.id())
                .toUri();

        return ResponseEntity.created(location).body(created);
    }

    // PUT de uma usina já existente
    @PutMapping(value = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<EnergyGenerationPlantResponse> update(@PathVariable Integer id, @Valid @RequestBody EnergyGenerationPlantRequest request) {
        return ResponseEntity.ok(service.update(id, request));
    }

    // PATCH para desativar uma usina
    @PatchMapping(value = "/{id}/deactivate")
    public ResponseEntity<EnergyGenerationPlantResponse> deactivate(@PathVariable Integer id) {
        return ResponseEntity.ok(service.deactivate(id));
    }

    // PATCH para reativar uma usina
    @PatchMapping(value = "/{id}/reactivate")
    public ResponseEntity<EnergyGenerationPlantResponse> reactivate(@PathVariable Integer id) {
        return ResponseEntity.ok(service.reactivate(id));
    }
}
