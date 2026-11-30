package com.joao_v_marques.dashboard_esg.shared.exceptions;

// Arquivo enviado recusado pela validação (vazio, grande demais, tipo não permitido) -> 400
public class InvalidFileException extends RuntimeException {

    public InvalidFileException(String message) {
        super(message);
    }
}
