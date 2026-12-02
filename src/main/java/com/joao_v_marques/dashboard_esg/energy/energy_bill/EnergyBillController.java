package com.joao_v_marques.dashboard_esg.energy.energy_bill;

import com.joao_v_marques.dashboard_esg.energy.energy_bill.dto.EnergyBillRequest;
import com.joao_v_marques.dashboard_esg.energy.energy_bill.dto.EnergyBillResponse;
import com.joao_v_marques.dashboard_esg.energy.energy_bill.dto.EnergyBillSummaryResponse;
import com.joao_v_marques.dashboard_esg.shared.security.UserPrincipal;
import com.joao_v_marques.dashboard_esg.shared.storage.FileDownloads;
import jakarta.validation.Valid;
import org.springframework.core.io.Resource;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.List;

@RestController
@RequestMapping("/api/energy-bills")
public class EnergyBillController {

    private final EnergyBillService service;

    public EnergyBillController(EnergyBillService service) {
        this.service = service;
    }

    // GET da lista de faturas (resumo: sem leituras e sem itens)
    @GetMapping
    public List<EnergyBillSummaryResponse> findAll() {
        return service.findAll();
    }

    // GET da fatura completa, com leituras e itens
    @GetMapping(value = "/{id}")
    public EnergyBillResponse findById(@PathVariable Integer id) {
        return service.findById(id);
    }

    // GET do PDF da fatura: abre no navegador (FileDownloads)
    @GetMapping(value = "/{id}/file")
    public ResponseEntity<Resource> file(@PathVariable Integer id) {
        return FileDownloads.of(service.loadFile(id));
    }

    // POST da fatura com itens: parte "data" (JSON) e parte "file" (PDF, opcional)
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<EnergyBillResponse> create(
            @Valid @RequestPart("data") EnergyBillRequest request,
            @RequestPart(value = "file", required = false) MultipartFile file,
            @AuthenticationPrincipal UserPrincipal currentUser
    ) {
        EnergyBillResponse created = service.create(request, file, currentUser);

        URI location = ServletUriComponentsBuilder.fromCurrentRequest()
                .path("/{id}")
                .buildAndExpand(created.id())
                .toUri();

        return ResponseEntity.created(location).body(created);
    }

    // PUT da fatura: os itens enviados substituem os anteriores; o PDF, se vier, substitui o anterior
    @PutMapping(value = "/{id}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<EnergyBillResponse> update(
            @PathVariable Integer id,
            @Valid @RequestPart("data") EnergyBillRequest request,
            @RequestPart(value = "file", required = false) MultipartFile file,
            @AuthenticationPrincipal UserPrincipal currentUser
    ) {
        return ResponseEntity.ok(service.update(id, request, file, currentUser));
    }
}
