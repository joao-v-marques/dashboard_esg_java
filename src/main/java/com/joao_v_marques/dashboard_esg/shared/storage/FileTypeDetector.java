package com.joao_v_marques.dashboard_esg.shared.storage;

import com.joao_v_marques.dashboard_esg.shared.exceptions.StorageException;
import org.apache.tika.Tika;
import org.apache.tika.mime.MediaType;
import org.apache.tika.mime.MediaTypeRegistry;
import org.apache.tika.mime.MimeTypes;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;

// Detecta o tipo real do arquivo pelos primeiros bytes (assinatura), sem confiar no Content-Type do navegador
@Component
public class FileTypeDetector {

    private static final String UNKNOWN = MediaType.OCTET_STREAM.toString();
    private static final MimeTypes MIME_TYPES = MimeTypes.getDefaultMimeTypes();
    private static final MediaTypeRegistry REGISTRY = MIME_TYPES.getMediaTypeRegistry();

    // Quantidade de bytes do início do arquivo que as assinaturas do Tika precisam para decidir
    private static final int HEADER_LENGTH = MIME_TYPES.getMinLength();

    // Thread-safe: uma instância atende todas as requisições
    private final Tika tika = new Tika();

    public String detect(InputStream content, String fileName) {
        byte[] header = readHeader(content);

        // Sem assinatura conhecida, a extensão não pode decidir sozinha: um binário qualquer
        // renomeado para .pdf passaria como PDF
        String byContent = tika.detect(header);
        if (UNKNOWN.equals(byContent)) {
            return UNKNOWN;
        }

        // O nome só pode refinar o tipo do conteúdo (ZIP vira DOCX/XLSX, OLE2 vira DOC/XLS).
        // Se a extensão contradiz a assinatura (PDF renomeado para .png), prevalece a assinatura
        String byContentAndName = tika.detect(header, fileName);
        return isRefinement(byContentAndName, byContent) ? byContentAndName : byContent;
    }

    // Lê só o cabeçalho, num buffer próprio: a detecção não depende de mark/reset do stream recebido
    private byte[] readHeader(InputStream content) {
        try {
            return content.readNBytes(HEADER_LENGTH);
        } catch (IOException ex) {
            throw new StorageException("Falha ao ler o arquivo para detectar o tipo", ex);
        }
    }

    // O tipo sugerido pelo nome só vale se for o próprio tipo do conteúdo ou uma especialização dele
    private boolean isRefinement(String candidate, String byContent) {
        return candidate.equals(byContent)
                || REGISTRY.isSpecializationOf(MediaType.parse(candidate), MediaType.parse(byContent));
    }
}
