package com.joao_v_marques.dashboard_esg.shared.storage;

import org.springframework.core.io.Resource;

import java.io.InputStream;

// Porta de armazenamento físico dos arquivos: só conhece chave e bytes, nada de banco ou usuário.
// Hoje a implementação é o LocalFileStorage (disco); um adapter S3/MinIO entraria aqui sem mudar os módulos
public interface FileStorage {

    // Grava o conteúdo na chave informada. Nunca sobrescreve: chave já existente é erro
    void store(String key, InputStream content);

    // Lê o arquivo da chave. Arquivo ausente é inconsistência com o banco -> StorageException
    Resource load(String key);

    // Remove o arquivo da chave; chave inexistente não é erro
    void delete(String key);
}
