package com.joao_v_marques.dashboard_esg.shared.storage;

import com.joao_v_marques.dashboard_esg.shared.exceptions.InvalidFileException;
import com.joao_v_marques.dashboard_esg.users.user.User;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.unit.DataSize;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StoredFileServiceTest {

    private static final FilePolicy PDF_ONLY = new FilePolicy(Set.of(FileTypes.PDF), DataSize.ofMegabytes(1));
    private static final String KEY_PATTERN = "\\d{4}/\\d{2}/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

    private final StoredFileRepository repository = mock(StoredFileRepository.class);
    private final FileStorage fileStorage = mock(FileStorage.class);
    private final StoredFileService service = new StoredFileService(repository, fileStorage, new FileTypeDetector());
    private final User uploader = new User();

    @BeforeEach
    void setUp() {
        // Simula a transação aberta pelo @Transactional, para registrar a limpeza no rollback
        TransactionSynchronizationManager.initSynchronization();
        when(repository.save(any(StoredFile.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @AfterEach
    void tearDown() {
        TransactionSynchronizationManager.clearSynchronization();
    }

    @Test
    void storesWithDetectedTypeAndGeneratedKey() {
        // Navegador diz PNG, mas o conteúdo é PDF: vale o conteúdo
        MockMultipartFile file = new MockMultipartFile("file", "contrato.pdf", "image/png", FileTypeDetectorTest.PDF_BYTES);

        StoredFile stored = service.store(file, PDF_ONLY, uploader);

        assertThat(stored.getStorageKey()).matches(KEY_PATTERN);
        assertThat(stored.getContentType()).isEqualTo(FileTypes.PDF);
        assertThat(stored.getOriginalName()).isEqualTo("contrato.pdf");
        assertThat(stored.getSizeBytes()).isEqualTo(FileTypeDetectorTest.PDF_BYTES.length);
        assertThat(stored.getUploadedBy()).isSameAs(uploader);
        verify(fileStorage).store(eq(stored.getStorageKey()), any());
    }

    @Test
    void rejectedFileNeverReachesTheDisk() {
        MockMultipartFile file = new MockMultipartFile("file", "foto.pdf", "application/pdf", FileTypeDetectorTest.PNG_BYTES);

        assertThatThrownBy(() -> service.store(file, PDF_ONLY, uploader))
                .isInstanceOf(InvalidFileException.class);

        verify(fileStorage, never()).store(anyString(), any());
        verify(repository, never()).save(any());
    }

    @Test
    void deletesTheFileWhenTheTransactionRollsBack() {
        StoredFile stored = service.store(pdf("contrato.pdf"), PDF_ONLY, uploader);

        completeTransaction(TransactionSynchronization.STATUS_ROLLED_BACK);

        verify(fileStorage).delete(stored.getStorageKey());
    }

    @Test
    void keepsTheFileWhenTheTransactionCommits() {
        service.store(pdf("contrato.pdf"), PDF_ONLY, uploader);

        completeTransaction(TransactionSynchronization.STATUS_COMMITTED);

        verify(fileStorage, never()).delete(anyString());
    }

    @Test
    void removesClientPathFromTheFileName() {
        StoredFile stored = service.store(pdf("C:\\pasta\\..\\doc.pdf"), PDF_ONLY, uploader);

        assertThat(stored.getOriginalName()).isEqualTo("doc.pdf");
    }

    @Test
    void truncatesLongNamesKeepingTheExtension() {
        StoredFile stored = service.store(pdf("a".repeat(300) + ".pdf"), PDF_ONLY, uploader);

        assertThat(stored.getOriginalName()).hasSize(255).endsWith(".pdf");
    }

    @Test
    void rejectsFileWithoutName() {
        assertThatThrownBy(() -> service.store(pdf("   "), PDF_ONLY, uploader))
                .isInstanceOf(InvalidFileException.class);
    }

    private MockMultipartFile pdf(String name) {
        return new MockMultipartFile("file", name, "application/pdf", FileTypeDetectorTest.PDF_BYTES);
    }

    private void completeTransaction(int status) {
        TransactionSynchronizationManager.getSynchronizations()
                .forEach(synchronization -> synchronization.afterCompletion(status));
    }
}
