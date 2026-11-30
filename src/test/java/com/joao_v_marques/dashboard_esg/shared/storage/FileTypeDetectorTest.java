package com.joao_v_marques.dashboard_esg.shared.storage;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

class FileTypeDetectorTest {

    static final byte[] PDF_BYTES = "%PDF-1.7\n1 0 obj\n<<>>\nendobj\n%%EOF".getBytes(StandardCharsets.US_ASCII);
    static final byte[] PNG_BYTES = {
            (byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n',
            0, 0, 0, 0x0D, 'I', 'H', 'D', 'R', 0, 0, 0, 1, 0, 0, 0, 1, 8, 6, 0, 0, 0
    };

    private final FileTypeDetector detector = new FileTypeDetector();

    @Test
    void detectsBySignatureEvenWithWrongExtension() {
        assertThat(detector.detect(stream(PDF_BYTES), "foto.png")).isEqualTo(FileTypes.PDF);
    }

    @Test
    void detectsPng() {
        assertThat(detector.detect(stream(PNG_BYTES), "foto.png")).isEqualTo(FileTypes.PNG);
    }

    @Test
    void plainTextRenamedToPdfIsNotPdf() {
        byte[] text = "apenas um texto qualquer".getBytes(StandardCharsets.UTF_8);

        assertThat(detector.detect(stream(text), "contrato.pdf")).isNotEqualTo(FileTypes.PDF);
    }

    @Test
    void unknownBinaryRenamedToPdfIsNotPdf() {
        byte[] binary = {0x00, 0x13, 0x7F, (byte) 0xFE, 0x01, 0x02, (byte) 0x9C, 0x00, 0x11};

        assertThat(detector.detect(stream(binary), "contrato.pdf")).isNotEqualTo(FileTypes.PDF);
    }

    @Test
    void refinesZipIntoDocxByExtension() throws IOException {
        byte[] docx = zip("[Content_Types].xml", "word/document.xml");

        assertThat(detector.detect(stream(docx), "relatorio.docx")).isEqualTo(FileTypes.DOCX);
    }

    @Test
    void worksWithStreamsWithoutMarkSupport() {
        InputStream noMark = new FilterInputStream(stream(PDF_BYTES)) {
            @Override
            public boolean markSupported() {
                return false;
            }
        };

        assertThat(detector.detect(noMark, "contrato.pdf")).isEqualTo(FileTypes.PDF);
    }

    private static InputStream stream(byte[] bytes) {
        return new ByteArrayInputStream(bytes);
    }

    private static byte[] zip(String... entries) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (String entry : entries) {
                zip.putNextEntry(new ZipEntry(entry));
                zip.write("<xml/>".getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }
}
