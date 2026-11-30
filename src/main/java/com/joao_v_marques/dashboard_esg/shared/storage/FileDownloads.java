package com.joao_v_marques.dashboard_esg.shared.storage;

import com.joao_v_marques.dashboard_esg.shared.storage.dto.FileContent;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.nio.charset.StandardCharsets;

// Monta a resposta HTTP de download para os controllers dos módulos (a autorização fica com o módulo dono do arquivo)
public final class FileDownloads {

    private static final MediaType SVG = MediaType.parseMediaType("image/svg+xml");

    private FileDownloads() {
    }

    public static ResponseEntity<Resource> of(FileContent content) {
        MediaType mediaType = MediaType.parseMediaType(content.contentType());

        // filename com charset gera o filename* (RFC 5987), para nomes com acento chegarem corretos
        ContentDisposition disposition = dispositionFor(mediaType)
                .filename(content.fileName(), StandardCharsets.UTF_8)
                .build();

        return ResponseEntity.ok()
                .contentType(mediaType)
                .contentLength(content.size())
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .body(content.resource());
    }

    // PDF e imagens abrem no navegador; o resto baixa. SVG sempre baixa: pode conter script
    // e, aberto inline na mesma origem da aplicação, viraria XSS
    private static ContentDisposition.Builder dispositionFor(MediaType mediaType) {
        boolean viewable = MediaType.APPLICATION_PDF.equalsTypeAndSubtype(mediaType)
                || ("image".equals(mediaType.getType()) && !SVG.equalsTypeAndSubtype(mediaType));

        return viewable ? ContentDisposition.inline() : ContentDisposition.attachment();
    }
}
