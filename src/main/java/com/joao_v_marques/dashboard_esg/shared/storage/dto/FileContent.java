package com.joao_v_marques.dashboard_esg.shared.storage.dto;

import org.springframework.core.io.Resource;

// Conteúdo de um arquivo pronto para download: os bytes (Resource) e os metadados do cabeçalho HTTP
public record FileContent(
        Resource resource,
        String fileName,
        String contentType,
        long size
) {
}
