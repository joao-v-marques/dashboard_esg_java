package com.joao_v_marques.dashboard_esg.shared.storage;

import com.joao_v_marques.dashboard_esg.shared.exceptions.InvalidFileException;
import org.springframework.util.unit.DataSize;

import java.util.Set;

// Regras de aceite de arquivo definidas por cada módulo (ex.: documentos de qualificação aceitam PDF e Office até 8MB).
// O maxSize não pode passar do spring.servlet.multipart.max-file-size: acima dele o upload é barrado antes de chegar aqui (413)
public record FilePolicy(Set<String> allowedContentTypes, DataSize maxSize) {

    private static final long BYTES_PER_MB = DataSize.ofMegabytes(1).toBytes();

    public FilePolicy {
        if (allowedContentTypes == null || allowedContentTypes.isEmpty()) {
            throw new IllegalStateException("A FilePolicy precisa de ao menos um tipo de arquivo permitido.");
        }
        if (maxSize == null || maxSize.toBytes() <= 0) {
            throw new IllegalStateException("A FilePolicy precisa de um tamanho máximo positivo.");
        }

        allowedContentTypes = Set.copyOf(allowedContentTypes);
    }

    // Valida o arquivo antes de gravar no disco; o contentType é o detectado pelo conteúdo
    public void check(long size, String contentType) {
        if (size <= 0) {
            throw new InvalidFileException("O arquivo enviado está vazio.");
        }
        if (size > maxSize.toBytes()) {
            throw new InvalidFileException("O arquivo excede o tamanho máximo de " + formattedMaxSize() + ".");
        }
        if (!allowedContentTypes.contains(contentType)) {
            throw new InvalidFileException("Tipo de arquivo não permitido para este envio.");
        }
    }

    // Abaixo de 1MB mostra em KB, para a mensagem não virar "0 MB"
    private String formattedMaxSize() {
        long bytes = maxSize.toBytes();
        return bytes >= BYTES_PER_MB
                ? maxSize.toMegabytes() + " MB"
                : maxSize.toKilobytes() + " KB";
    }
}
