package com.joao_v_marques.dashboard_esg.energy.energy_bill_item_type;

import com.joao_v_marques.dashboard_esg.energy.energy_bill_item_type.dto.EnergyBillItemTypeRequest;
import com.joao_v_marques.dashboard_esg.energy.energy_bill_item_type.dto.EnergyBillItemTypeResponse;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.List;

@RestController
@RequestMapping("/api/energy-bill-item-types")
public class EnergyBillItemTypeController {

    private final EnergyBillItemTypeService service;

    public EnergyBillItemTypeController(EnergyBillItemTypeService service) {
        this.service = service;
    }

    // GET de todos os tipos de item de fatura cadastrados no sistema
    @GetMapping
    public List<EnergyBillItemTypeResponse> findAll() {
        return service.findAll();
    }

    // POST de um novo tipo de item de fatura
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<EnergyBillItemTypeResponse> create(@Valid @RequestBody EnergyBillItemTypeRequest request) {
        EnergyBillItemTypeResponse created = service.create(request);

        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(created.id())
                .toUri();

        return ResponseEntity.created(location).body(created);
    }

    // PUT de um tipo de item de fatura já existente
    @PutMapping(value = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<EnergyBillItemTypeResponse> update(@PathVariable Integer id, @Valid @RequestBody EnergyBillItemTypeRequest request) {
        return ResponseEntity.ok(service.update(id, request));
    }

    // PATCH para desativar um tipo de item de fatura
    @PatchMapping(value = "/{id}/deactivate")
    public ResponseEntity<EnergyBillItemTypeResponse> deactivate(@PathVariable Integer id) {
        return ResponseEntity.ok(service.deactivate(id));
    }

    // PATCH para reativar um tipo de item de fatura
    @PatchMapping(value = "/{id}/reactivate")
    public ResponseEntity<EnergyBillItemTypeResponse> reactivate(@PathVariable Integer id) {
        return ResponseEntity.ok(service.reactivate(id));
    }
}
