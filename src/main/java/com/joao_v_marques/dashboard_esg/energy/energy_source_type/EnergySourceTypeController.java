package com.joao_v_marques.dashboard_esg.energy.energy_source_type;

import com.joao_v_marques.dashboard_esg.energy.energy_source_type.dto.EnergySourceTypeRequest;
import com.joao_v_marques.dashboard_esg.energy.energy_source_type.dto.EnergySourceTypeResponse;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.List;

@RestController
@RequestMapping("/api/energy-source-types")
public class EnergySourceTypeController {

    private final EnergySourceTypeService service;

    public EnergySourceTypeController(EnergySourceTypeService service) {
        this.service = service;
    }

    // GET de todas as fontes de energia cadastradas no sistema
    @GetMapping
    public List<EnergySourceTypeResponse> findAll() {
        return service.findAll();
    }

    // POST de uma nova fonte de energia
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<EnergySourceTypeResponse> create(@Valid @RequestBody EnergySourceTypeRequest request) {
        EnergySourceTypeResponse created = service.create(request);

        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(created.id())
                .toUri();

        return ResponseEntity.created(location).body(created);
    }

    // PUT de uma fonte de energia já existente
    @PutMapping(value = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<EnergySourceTypeResponse> update(@PathVariable Integer id, @Valid @RequestBody EnergySourceTypeRequest request) {
        return ResponseEntity.ok(service.update(id, request));
    }

    // PATCH para desativar uma fonte de energia
    @PatchMapping(value = "/{id}/deactivate")
    public ResponseEntity<EnergySourceTypeResponse> deactivate(@PathVariable Integer id) {
        return ResponseEntity.ok(service.deactivate(id));
    }

    // PATCH para reativar uma fonte de energia
    @PatchMapping(value = "/{id}/reactivate")
    public ResponseEntity<EnergySourceTypeResponse> reactivate(@PathVariable Integer id) {
        return ResponseEntity.ok(service.reactivate(id));
    }
}
