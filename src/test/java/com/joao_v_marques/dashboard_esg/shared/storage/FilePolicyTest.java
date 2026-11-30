package com.joao_v_marques.dashboard_esg.shared.storage;

import com.joao_v_marques.dashboard_esg.shared.exceptions.InvalidFileException;
import org.junit.jupiter.api.Test;
import org.springframework.util.unit.DataSize;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class FilePolicyTest {

    private final FilePolicy policy = new FilePolicy(Set.of(FileTypes.PDF, FileTypes.PNG), DataSize.ofMegabytes(2));

    @Test
    void acceptsAllowedTypeWithinTheLimit() {
        assertThatCode(() -> policy.check(DataSize.ofMegabytes(2).toBytes(), FileTypes.PDF))
                .doesNotThrowAnyException();
    }

    @Test
    void rejectsEmptyFile() {
        assertThatThrownBy(() -> policy.check(0, FileTypes.PDF))
                .isInstanceOf(InvalidFileException.class)
                .hasMessage("O arquivo enviado está vazio.");
    }

    @Test
    void rejectsFileAboveTheLimit() {
        assertThatThrownBy(() -> policy.check(DataSize.ofMegabytes(2).toBytes() + 1, FileTypes.PDF))
                .isInstanceOf(InvalidFileException.class)
                .hasMessage("O arquivo excede o tamanho máximo de 2 MB.");
    }

    @Test
    void showsLimitInKilobytesBelowOneMegabyte() {
        FilePolicy small = new FilePolicy(Set.of(FileTypes.PDF), DataSize.ofKilobytes(500));

        assertThatThrownBy(() -> small.check(DataSize.ofKilobytes(501).toBytes(), FileTypes.PDF))
                .hasMessage("O arquivo excede o tamanho máximo de 500 KB.");
    }

    @Test
    void rejectsTypeOutsideTheList() {
        assertThatThrownBy(() -> policy.check(10, FileTypes.DOCX))
                .isInstanceOf(InvalidFileException.class)
                .hasMessage("Tipo de arquivo não permitido para este envio.");
    }

    @Test
    void requiresAtLeastOneAllowedType() {
        assertThatThrownBy(() -> new FilePolicy(Set.of(), DataSize.ofMegabytes(1)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void requiresPositiveMaxSize() {
        assertThatThrownBy(() -> new FilePolicy(Set.of(FileTypes.PDF), DataSize.ofBytes(0)))
                .isInstanceOf(IllegalStateException.class);
    }
}
