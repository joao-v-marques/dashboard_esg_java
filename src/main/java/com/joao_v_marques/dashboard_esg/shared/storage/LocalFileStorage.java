package com.joao_v_marques.dashboard_esg.shared.storage;

import com.joao_v_marques.dashboard_esg.shared.exceptions.StorageException;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

// Armazena os arquivos no disco, abaixo de app.storage.root-path (em produção, o volume /app/storage).
// As pastas são criadas sob demanda: sem permissão no disco, falha só o upload, não a subida da aplicação
@Component
public class LocalFileStorage implements FileStorage {

    private final Path root;

    public LocalFileStorage(StorageProperties properties) {
        this.root = properties.rootPath();
    }

    @Override
    public void store(String key, InputStream content) {
        Path target = resolve(key);

        // O ATOMIC_MOVE substitui o destino no Windows e no Linux, então a checagem precisa ser explícita
        if (Files.exists(target)) {
            throw new StorageException("Já existe um arquivo na chave " + key);
        }

        Path temp = null;

        try {
            Files.createDirectories(target.getParent());

            // Grava num temporário da mesma pasta e só então move: um upload interrompido nunca
            // deixa arquivo pela metade na chave final
            temp = Files.createTempFile(target.getParent(), ".upload-", ".tmp");
            Files.copy(content, temp, StandardCopyOption.REPLACE_EXISTING);
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException ex) {
            deleteQuietly(temp);
            throw new StorageException("Falha ao gravar o arquivo " + target, ex);
        }
    }

    @Override
    public Resource load(String key) {
        Path path = resolve(key);

        if (!Files.isRegularFile(path)) {
            throw new StorageException("Arquivo registrado no banco não existe no disco: " + path);
        }

        return new FileSystemResource(path);
    }

    @Override
    public void delete(String key) {
        Path path = resolve(key);

        try {
            Files.deleteIfExists(path);
        } catch (IOException ex) {
            throw new StorageException("Falha ao remover o arquivo " + path, ex);
        }
    }

    // Converte a chave em caminho e barra path traversal: o resultado precisa continuar dentro da raiz
    private Path resolve(String key) {
        Path path = root.resolve(key).normalize();

        if (!path.startsWith(root) || path.equals(root)) {
            throw new StorageException("Chave de armazenamento fora da pasta raiz: " + key);
        }

        return path;
    }

    // Limpeza do temporário após falha; erro aqui não pode esconder a falha original
    private void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }

        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // O temporário começa com ".upload-": se sobrar, é identificável e não é lido por ninguém
        }
    }
}
