package com.joao_v_marques.dashboard_esg.shared.storage;

import com.joao_v_marques.dashboard_esg.shared.exceptions.StorageException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.core.io.Resource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalFileStorageTest {

    private static final String KEY = "2026/11/3f2a9c1e-0000-4000-8000-000000000001";

    @TempDir
    Path root;

    private LocalFileStorage storage;

    @BeforeEach
    void setUp() {
        storage = new LocalFileStorage(new StorageProperties(root));
    }

    @Test
    void storesAndLoadsTheSameContentCreatingTheFolders() throws IOException {
        byte[] content = "conteúdo do documento".getBytes(StandardCharsets.UTF_8);

        storage.store(KEY, new ByteArrayInputStream(content));
        Resource loaded = storage.load(KEY);

        assertThat(root.resolve(KEY)).isRegularFile();
        assertThat(loaded.getContentAsByteArray()).isEqualTo(content);
    }

    @Test
    void rejectsKeyOutsideTheRootFolder() {
        assertThatThrownBy(() -> storage.store("../fora", stream("x")))
                .isInstanceOf(StorageException.class);

        assertThat(root.resolveSibling("fora")).doesNotExist();
    }

    @Test
    void neverOverwritesAnExistingKey() throws IOException {
        storage.store(KEY, stream("original"));

        assertThatThrownBy(() -> storage.store(KEY, stream("substituto")))
                .isInstanceOf(StorageException.class);

        assertThat(Files.readString(root.resolve(KEY))).isEqualTo("original");
    }

    @Test
    void leavesNoTemporaryFileWhenTheUploadFailsMidway() throws IOException {
        InputStream brokenUpload = new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("conexão interrompida");
            }
        };

        assertThatThrownBy(() -> storage.store(KEY, brokenUpload))
                .isInstanceOf(StorageException.class);

        try (Stream<Path> files = Files.list(root.resolve(KEY).getParent())) {
            assertThat(files).isEmpty();
        }
    }

    @Test
    void deletesStoredFile() {
        storage.store(KEY, stream("x"));

        storage.delete(KEY);

        assertThat(root.resolve(KEY)).doesNotExist();
    }

    @Test
    void deletingMissingKeyIsNotAnError() {
        assertThatCode(() -> storage.delete(KEY)).doesNotThrowAnyException();
    }

    @Test
    void loadingMissingKeyIsAnInconsistency() {
        assertThatThrownBy(() -> storage.load(KEY))
                .isInstanceOf(StorageException.class);
    }

    private InputStream stream(String content) {
        return new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8));
    }
}
