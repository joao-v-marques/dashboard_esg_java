package com.joao_v_marques.dashboard_esg.suppliers.supplier_registration;

import com.joao_v_marques.dashboard_esg.shared.security.UserPrincipal;
import com.joao_v_marques.dashboard_esg.suppliers.supplier_registration.dto.SupplierRegistrationRequest;
import com.joao_v_marques.dashboard_esg.suppliers.supplier_registration.dto.SupplierRegistrationResponse;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.List;

@RestController
@RequestMapping("/api/suppliers/registration")
public class SupplierRegistrationController {

    private final SupplierRegistrationService service;

    public SupplierRegistrationController(SupplierRegistrationService service) {
        this.service = service;
    }

    // POST do cadastro atômico: fornecedor + ficha de qualificação + documentos, tudo ou nada
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<SupplierRegistrationResponse> register(
            @Valid @RequestPart("data") SupplierRegistrationRequest request,
            @RequestPart("files") List<MultipartFile> files,
            @AuthenticationPrincipal UserPrincipal currentUser
    ) {
        SupplierRegistrationResponse created = service.register(request, files, currentUser);

        // A partir da raiz da aplicação: o recurso criado é o fornecedor, não a rota de cadastro
        URI location = ServletUriComponentsBuilder.fromCurrentContextPath()
                .path("/api/suppliers/{id}")
                .buildAndExpand(created.supplier().id())
                .toUri();

        return ResponseEntity.created(location).body(created);
    }
}
