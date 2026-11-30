package com.joao_v_marques.dashboard_esg.shared.storage;

import com.joao_v_marques.dashboard_esg.shared.exceptions.InvalidFileException;
import com.joao_v_marques.dashboard_esg.shared.exceptions.StorageException;
import com.joao_v_marques.dashboard_esg.shared.storage.dto.FileContent;
import com.joao_v_marques.dashboard_esg.users.user.User;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.UUID;
import java.util.regex.Pattern;

// API pública do storage para os outros módulos: valida, grava os bytes no FileStorage e registra os metadados.
// O módulo que chama decide as regras (FilePolicy) e associa o StoredFile retornado na própria entidade
@Service
public class StoredFileService {

    private static final Logger log = LoggerFactory.getLogger(StoredFileService.class);

    // Tamanho da coluna stored_files.original_name
    private static final int MAX_NAME_LENGTH = 255;
    // Extensões maiores que isso não são preservadas ao truncar o nome
    private static final int MAX_EXTENSION_LENGTH = 10;
    private static final Pattern CONTROL_CHARS = Pattern.compile("\\p{Cntrl}");
    private static final DateTimeFormatter KEY_FOLDER = DateTimeFormatter.ofPattern("yyyy/MM");

    private final StoredFileRepository repository;
    private final FileStorage fileStorage;
    private final FileTypeDetector typeDetector;

    public StoredFileService(StoredFileRepository repository, FileStorage fileStorage, FileTypeDetector typeDetector) {
        this.repository = repository;
        this.fileStorage = fileStorage;
        this.typeDetector = typeDetector;
    }

    @Transactional
    public StoredFile store(MultipartFile file, FilePolicy policy, User uploadedBy) {
        String originalName = sanitizeFileName(file.getOriginalFilename());
        String contentType = checkedContentType(file, originalName, policy);

        String storageKey = newStorageKey();
        writeContent(file, storageKey);
        deleteOnRollback(storageKey);

        StoredFile storedFile = new StoredFile();
        storedFile.setStorageKey(storageKey);
        storedFile.setOriginalName(originalName);
        storedFile.setContentType(contentType);
        storedFile.setSizeBytes(file.getSize());
        storedFile.setUploadedBy(uploadedBy);

        return repository.save(storedFile);
    }

    // Mesmas validações do store, sem gravar nada: permite recusar um envio com vários arquivos
    // antes que qualquer um deles chegue no disco
    public void validate(MultipartFile file, FilePolicy policy) {
        checkedContentType(file, sanitizeFileName(file.getOriginalFilename()), policy);
    }

    public FileContent load(StoredFile file) {
        return new FileContent(
                fileStorage.load(file.getStorageKey()),
                file.getOriginalName(),
                file.getContentType(),
                file.getSizeBytes()
        );
    }

    // Valida antes de gravar: arquivo recusado nunca chega no disco
    private String checkedContentType(MultipartFile file, String fileName, FilePolicy policy) {
        String contentType = detectContentType(file, fileName);
        policy.check(file.getSize(), contentType);
        return contentType;
    }

    private String detectContentType(MultipartFile file, String fileName) {
        try (InputStream content = file.getInputStream()) {
            return typeDetector.detect(content, fileName);
        } catch (IOException ex) {
            throw new StorageException("Falha ao ler o arquivo enviado para detectar o tipo", ex);
        }
    }

    private void writeContent(MultipartFile file, String storageKey) {
        try (InputStream content = file.getInputStream()) {
            fileStorage.store(storageKey, content);
        } catch (IOException ex) {
            throw new StorageException("Falha ao ler o arquivo enviado", ex);
        }
    }

    // O disco não participa da transação: se o banco der rollback (aqui ou no módulo que chamou),
    // o arquivo já gravado é removido para não ficar órfão
    private void deleteOnRollback(String storageKey) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_COMMITTED) {
                    return;
                }

                try {
                    fileStorage.delete(storageKey);
                } catch (StorageException ex) {
                    log.warn("Arquivo órfão após rollback, remova manualmente: {}", storageKey, ex);
                }
            }
        });
    }

    // Pasta por ano/mês e UUID como nome: nunca usa o nome enviado pelo usuário no disco
    private String newStorageKey() {
        return LocalDate.now().format(KEY_FOLDER) + "/" + UUID.randomUUID();
    }

    // O nome original só é exibido e vai no Content-Disposition, mas ainda assim é limpo:
    // sem caminho do cliente (alguns navegadores mandam C:\...\arquivo.pdf), sem caracteres de controle
    private String sanitizeFileName(String rawName) {
        String name = rawName == null ? "" : rawName.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1);
        name = CONTROL_CHARS.matcher(name).replaceAll("").strip();

        if (name.isEmpty()) {
            throw new InvalidFileException("Envie um arquivo com nome válido.");
        }

        return truncatePreservingExtension(name);
    }

    private String truncatePreservingExtension(String name) {
        if (name.length() <= MAX_NAME_LENGTH) {
            return name;
        }

        int dot = name.lastIndexOf('.');
        String extension = dot > 0 && name.length() - dot <= MAX_EXTENSION_LENGTH ? name.substring(dot) : "";

        return name.substring(0, MAX_NAME_LENGTH - extension.length()) + extension;
    }
}
