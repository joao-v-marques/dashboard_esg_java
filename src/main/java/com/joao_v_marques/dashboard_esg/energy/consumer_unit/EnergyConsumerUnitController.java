package com.joao_v_marques.dashboard_esg.energy.consumer_unit;

import com.joao_v_marques.dashboard_esg.energy.consumer_unit.dto.EnergyConsumerUnitRequest;
import com.joao_v_marques.dashboard_esg.energy.consumer_unit.dto.EnergyConsumerUnitResponse;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.List;

@RestController
@RequestMapping("/api/energy-consumer-units")
public class EnergyConsumerUnitController {

    private final EnergyConsumerUnitService service;

    public EnergyConsumerUnitController(EnergyConsumerUnitService service) {
        this.service = service;
    }

    // GET de todas as UCs cadastradas no sistema
    @GetMapping
    public List<EnergyConsumerUnitResponse> findAll() {
        return service.findAll();
    }

    // POST de uma nova UC
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<EnergyConsumerUnitResponse> create(@Valid @RequestBody EnergyConsumerUnitRequest request) {
        EnergyConsumerUnitResponse created = service.create(request);

        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(created.id())
                .toUri();

        return ResponseEntity.created(location).body(created);
    }

    // PUT de uma UC já existente
    @PutMapping(value = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<EnergyConsumerUnitResponse> update(@PathVariable Integer id, @Valid @RequestBody EnergyConsumerUnitRequest request) {
        return ResponseEntity.ok(service.update(id, request));
    }

    // PATCH para desativar uma UC
    @PatchMapping(value = "/{id}/deactivate")
    public ResponseEntity<EnergyConsumerUnitResponse> deactivate(@PathVariable Integer id) {
        return ResponseEntity.ok(service.deactivate(id));
    }

    // PATCH para reativar uma UC
    @PatchMapping(value = "/{id}/reactivate")
    public ResponseEntity<EnergyConsumerUnitResponse> reactivate(@PathVariable Integer id) {
        return ResponseEntity.ok(service.reactivate(id));
    }
}
