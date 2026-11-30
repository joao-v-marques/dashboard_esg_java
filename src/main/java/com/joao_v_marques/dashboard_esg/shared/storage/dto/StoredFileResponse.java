package com.joao_v_marques.dashboard_esg.shared.storage.dto;

import com.joao_v_marques.dashboard_esg.shared.storage.StoredFile;

import java.time.OffsetDateTime;

// Dados públicos de um arquivo, para os módulos embutirem nas próprias respostas.
// A storageKey fica de fora: é detalhe interno de onde o arquivo está guardado
public record StoredFileResponse(
        Integer id,
        String originalName,
        String contentType,
        long sizeBytes,
        OffsetDateTime createdAt
) {

    public static StoredFileResponse from(StoredFile file) {
        return new StoredFileResponse(
                file.getId(),
                file.getOriginalName(),
                file.getContentType(),
                file.getSizeBytes(),
                file.getCreatedAt()
        );
    }
}
