package com.joao_v_marques.dashboard_esg.shared.exceptions;

// Falha ao gravar/ler arquivos no storage (disco sem permissão, arquivo sumido, I/O) -> 500.
// A mensagem fica só no log: pode conter caminho do servidor, então o cliente recebe um texto genérico
public class StorageException extends RuntimeException {

    public StorageException(String message) {
        super(message);
    }

    public StorageException(String message, Throwable cause) {
        super(message, cause);
    }
}
