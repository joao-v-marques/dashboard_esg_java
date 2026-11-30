package com.joao_v_marques.dashboard_esg.shared.storage;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;

@ConfigurationProperties("app.storage")
public record StorageProperties(Path rootPath) {

    public StorageProperties {
        if (rootPath == null) {
            throw new IllegalStateException("Configure o caminho dos arquivos no app.storage.root-path.");
        }

        rootPath = rootPath.toAbsolutePath().normalize();
    }
}
