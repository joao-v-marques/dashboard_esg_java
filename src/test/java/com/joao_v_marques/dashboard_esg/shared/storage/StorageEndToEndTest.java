package com.joao_v_marques.dashboard_esg.shared.storage;

import com.joao_v_marques.dashboard_esg.shared.security.JwtService;
import com.joao_v_marques.dashboard_esg.shared.security.UserPrincipal;
import com.joao_v_marques.dashboard_esg.shared.storage.dto.StoredFileResponse;
import com.joao_v_marques.dashboard_esg.users.user.User;
import com.joao_v_marques.dashboard_esg.users.user.UserRepository;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.Resource;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Service;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.unit.DataSize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;

// Teste ponta a ponta do storage: Tomcat real (limites de multipart), Spring Security (JWT), Postgres real
// (Flyway + FK + rollback) e disco real. Roda só com -De2e.db.url=jdbc:postgresql://... apontando para um banco
// DESCARTÁVEL: o teste grava linhas em stored_files
@EnabledIfSystemProperty(named = "e2e.db.url", matches = ".+")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import({StorageEndToEndTest.TestFileController.class, StorageEndToEndTest.FailingModuleService.class})
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class StorageEndToEndTest {

    static final FilePolicy POLICY = new FilePolicy(
            Set.of(FileTypes.PDF, FileTypes.PNG, FileTypes.DOCX), DataSize.ofMegabytes(8));

    @TempDir
    static Path storageRoot;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getProperty("e2e.db.url"));
        registry.add("spring.datasource.password", () -> System.getProperty("e2e.db.password", "e2e"));
        registry.add("app.storage.root-path", () -> storageRoot.toString());
    }

    @LocalServerPort
    int port;

    @Autowired
    JwtService jwtService;

    @Autowired
    StoredFileRepository repository;

    @Autowired
    JdbcTemplate jdbc;

    private final HttpClient http = HttpClient.newHttpClient();

    // ---------- Cenários ----------

    // O disco (@TempDir) nasce vazio a cada execução; o banco descartável precisa começar igual
    @Test
    @Order(0)
    void startsFromAnEmptyTable() {
        jdbc.update("DELETE FROM stored_files");
    }

    @Test
    @Order(1)
    void uploadAndDownloadRoundTripKeepsBytesAndAccentedName() throws Exception {
        byte[] pdf = pdf(200_000);
        String name = "Relatório final ação.pdf";

        HttpResponse<String> upload = upload("/upload", "file", name, "application/octet-stream", pdf);
        assertThat(upload.statusCode()).as(upload.body()).isEqualTo(200);

        Integer id = idOf(upload.body());
        StoredFile row = repository.findById(id).orElseThrow();
        assertThat(row.getContentType()).isEqualTo(FileTypes.PDF);
        assertThat(row.getOriginalName()).isEqualTo(name);
        assertThat(row.getSizeBytes()).isEqualTo(pdf.length);
        assertThat(upload.body()).doesNotContain(row.getStorageKey());
        assertThat(Files.readAllBytes(storageRoot.resolve(row.getStorageKey()))).isEqualTo(pdf);

        HttpResponse<byte[]> download = get("/files/" + id, null);
        assertThat(download.statusCode()).isEqualTo(200);
        assertThat(download.body()).isEqualTo(pdf);
        assertThat(download.headers().firstValue("Content-Type")).hasValue("application/pdf");
        assertThat(download.headers().firstValueAsLong("Content-Length")).hasValue(pdf.length);
        assertThat(download.headers().firstValue("X-Content-Type-Options")).hasValue("nosniff");
        String disposition = download.headers().firstValue("Content-Disposition").orElseThrow();
        System.out.println("[e2e] Content-Disposition: " + disposition);
        assertThat(disposition).startsWith("inline").contains("filename*=UTF-8''Relat%C3%B3rio");
    }

    @Test
    @Order(2)
    void rangeRequestIsServedPartially() throws Exception {
        byte[] pdf = pdf(50_000);
        Integer id = idOf(upload("/upload", "file", "range.pdf", "application/pdf", pdf).body());

        HttpResponse<byte[]> partial = get("/files/" + id, "bytes=0-9");

        assertThat(partial.statusCode()).isEqualTo(206);
        assertThat(partial.body()).isEqualTo(Arrays.copyOf(pdf, 10));
    }

    @Test
    @Order(3)
    void docxIsDetectedAndAlwaysDownloadedAsAttachment() throws Exception {
        Integer id = idOf(upload("/upload", "file", "planilha.docx", "application/pdf", docx()).body());

        assertThat(repository.findById(id).orElseThrow().getContentType()).isEqualTo(FileTypes.DOCX);
        HttpResponse<byte[]> download = get("/files/" + id, null);
        assertThat(download.headers().firstValue("Content-Disposition").orElseThrow()).startsWith("attachment");
    }

    @Test
    @Order(4)
    void disguisedAndEmptyFilesAreRejectedWithoutTouchingDiskOrDatabase() throws Exception {
        long rowsBefore = rows();
        long filesBefore = filesOnDisk();

        HttpResponse<String> textAsPdf = upload("/upload", "file", "contrato.pdf", "application/pdf", "texto".getBytes(StandardCharsets.UTF_8));
        HttpResponse<String> exeAsPdf = upload("/upload", "file", "contrato.pdf", "application/pdf", new byte[]{'M', 'Z', (byte) 0x90, 0, 3, 0, 0, 0, 4, 0});
        HttpResponse<String> empty = upload("/upload", "file", "vazio.pdf", "application/pdf", new byte[0]);

        for (HttpResponse<String> response : List.of(textAsPdf, exeAsPdf)) {
            assertThat(response.statusCode()).as(response.body()).isEqualTo(400);
            assertThat(response.body()).contains("Tipo de arquivo não permitido");
        }
        assertThat(empty.statusCode()).isEqualTo(400);
        assertThat(empty.body()).contains("vazio");

        assertThat(rows()).isEqualTo(rowsBefore);
        assertThat(filesOnDisk()).isEqualTo(filesBefore);
    }

    // A política aceita PNG: o arquivo passa, mas com o tipo real. O nome original mantém o ".pdf" enganoso
    @Test
    @Order(4)
    void pngNamedAsPdfIsStoredWithTheRealType() throws Exception {
        HttpResponse<String> response = upload("/upload", "file", "contrato.pdf", "application/pdf", FileTypeDetectorTest.PNG_BYTES);

        assertThat(response.statusCode()).isEqualTo(200);
        StoredFile row = repository.findById(idOf(response.body())).orElseThrow();
        assertThat(row.getContentType()).isEqualTo(FileTypes.PNG);
        assertThat(row.getOriginalName()).isEqualTo("contrato.pdf");
    }

    @Test
    @Order(5)
    void missingFilePartIs400() throws Exception {
        HttpResponse<String> response = upload("/upload", "outro", "a.pdf", "application/pdf", pdf(100));

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("Envie o campo 'file'");
    }

    @Test
    @Order(6)
    void fileAboveMultipartLimitIs413Json() throws Exception {
        long rowsBefore = rows();

        HttpResponse<String> response = upload("/upload", "file", "grande.pdf", "application/pdf", pdf((int) DataSize.ofMegabytes(8).toBytes() + 1));

        assertThat(response.statusCode()).isEqualTo(413);
        assertThat(response.body()).contains("tamanho máximo");
        assertThat(rows()).isEqualTo(rowsBefore);
    }

    // Nenhum arquivo passa de 8MB, mas a requisição inteira passa de 50MB (max-request-size):
    // 7 partes de 7,5MB = 52,5MB, abaixo dos 55MB do max-swallow-size para o 413 sair em JSON
    @Test
    @Order(6)
    void requestAboveMultipartLimitIs413Json() throws Exception {
        String boundary = "e2e-" + UUID.randomUUID();
        byte[] chunk = pdf((int) DataSize.ofKilobytes(7680).toBytes());
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        for (String part : List.of("file", "extra1", "extra2", "extra3", "extra4", "extra5", "extra6")) {
            body.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + part + "\"; filename=\"" + part
                    + ".pdf\"\r\nContent-Type: application/pdf\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            body.write(chunk);
            body.write("\r\n".getBytes(StandardCharsets.UTF_8));
        }
        body.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

        HttpResponse<String> response = http.send(HttpRequest.newBuilder(url("/upload"))
                        .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                        .header("Authorization", "Bearer " + jwtService.generateToken("admin"))
                        .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray())).build(),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).as(response.body()).isEqualTo(413);
        assertThat(response.body()).contains("tamanho máximo");
    }

    @Test
    @Order(7)
    void fileJustBelowTheLimitIsAcceptedIntact() throws Exception {
        byte[] pdf = pdf((int) DataSize.ofMegabytes(8).toBytes() - 1024);

        long start = System.nanoTime();
        HttpResponse<String> response = upload("/upload", "file", "quase8mb.pdf", "application/pdf", pdf);
        System.out.printf("[e2e] upload ~8MB: %d ms%n", (System.nanoTime() - start) / 1_000_000);

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        StoredFile row = repository.findById(idOf(response.body())).orElseThrow();
        assertThat(Files.readAllBytes(storageRoot.resolve(row.getStorageKey()))).isEqualTo(pdf);
    }

    @Test
    @Order(8)
    void rollbackInTheCallingModuleRemovesTheFileFromDisk() throws Exception {
        long rowsBefore = rows();
        long filesBefore = filesOnDisk();

        HttpResponse<String> response = upload("/upload-then-fail", "file", "doc.pdf", "application/pdf", pdf(1000));

        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(rows()).isEqualTo(rowsBefore);
        assertThat(filesOnDisk()).isEqualTo(filesBefore);
    }

    @Test
    @Order(9)
    void fileMissingOnDiskGives500WithoutLeakingThePath() throws Exception {
        Integer id = idOf(upload("/upload", "file", "sumido.pdf", "application/pdf", pdf(1000)).body());
        StoredFile row = repository.findById(id).orElseThrow();
        Files.delete(storageRoot.resolve(row.getStorageKey()));

        HttpResponse<byte[]> response = get("/files/" + id, null);
        String body = new String(response.body(), StandardCharsets.UTF_8);

        assertThat(response.statusCode()).isEqualTo(500);
        assertThat(body).contains("Não foi possível processar o arquivo").doesNotContain(row.getStorageKey());

        // Volta o arquivo para a checagem final de consistência banco x disco
        Files.write(storageRoot.resolve(row.getStorageKey()), pdf(1000));
    }

    @Test
    @Order(10)
    void unauthenticatedUploadIsRejectedBeforeAnyWrite() throws Exception {
        long filesBefore = filesOnDisk();

        HttpResponse<String> response = http.send(multipart("/upload", "file", "a.pdf", "application/pdf", pdf(100), false),
                HttpResponse.BodyHandlers.ofString());

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(filesOnDisk()).isEqualTo(filesBefore);
    }

    @Test
    @Order(11)
    void concurrentUploadsGetUniqueKeysAndAllLandOnDisk() throws Exception {
        int uploads = 40;
        byte[] pdf = pdf(500_000);

        long start = System.nanoTime();
        List<CompletableFuture<HttpResponse<String>>> futures = new ArrayList<>();
        for (int i = 0; i < uploads; i++) {
            futures.add(http.sendAsync(multipart("/upload", "file", "lote-" + i + ".pdf", "application/pdf", pdf, true),
                    HttpResponse.BodyHandlers.ofString()));
        }
        CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).join();
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;
        System.out.printf("[e2e] %d uploads concorrentes de 500KB: %d ms (%.1f uploads/s)%n",
                uploads, elapsedMs, uploads * 1000.0 / elapsedMs);

        Set<String> keys = new HashSet<>();
        for (CompletableFuture<HttpResponse<String>> future : futures) {
            HttpResponse<String> response = future.join();
            assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
            StoredFile row = repository.findById(idOf(response.body())).orElseThrow();
            keys.add(row.getStorageKey());
            assertThat(Files.size(storageRoot.resolve(row.getStorageKey()))).isEqualTo(pdf.length);
        }
        assertThat(keys).hasSize(uploads);
    }

    @Test
    @Order(99)
    void databaseAndDiskStayConsistentAndNoTempFilesAreLeft() throws IOException {
        try (Stream<Path> walk = Files.walk(storageRoot)) {
            List<Path> files = walk.filter(Files::isRegularFile).toList();
            System.out.println("[e2e] arquivos no disco: " + files.size() + " | linhas em stored_files: " + rows());

            assertThat(files).noneMatch(path -> path.getFileName().toString().startsWith(".upload-"));
            assertThat((long) files.size()).isEqualTo(rows());
        }
    }

    // ---------- Infra do teste ----------

    // Simula um módulo de negócio: expõe upload e download usando a API pública do storage
    @RestController
    @RequestMapping("/api/e2e-storage")
    static class TestFileController {

        private final StoredFileService storedFileService;
        private final StoredFileRepository repository;
        private final UserRepository userRepository;
        private final FailingModuleService failingModule;

        TestFileController(StoredFileService storedFileService, StoredFileRepository repository,
                           UserRepository userRepository, FailingModuleService failingModule) {
            this.storedFileService = storedFileService;
            this.repository = repository;
            this.userRepository = userRepository;
            this.failingModule = failingModule;
        }

        @PostMapping("/upload")
        StoredFileResponse upload(@RequestPart("file") MultipartFile file, @AuthenticationPrincipal UserPrincipal user) {
            User uploader = userRepository.getReferenceById(user.getId());
            return StoredFileResponse.from(storedFileService.store(file, POLICY, uploader));
        }

        @PostMapping("/upload-then-fail")
        void uploadThenFail(@RequestPart("file") MultipartFile file, @AuthenticationPrincipal UserPrincipal user) {
            failingModule.storeAndFail(file, userRepository.getReferenceById(user.getId()));
        }

        @GetMapping("/files/{id}")
        ResponseEntity<Resource> download(@PathVariable Integer id) {
            return FileDownloads.of(storedFileService.load(repository.findById(id).orElseThrow()));
        }
    }

    // Módulo que grava o arquivo e depois falha numa regra de negócio, na mesma transação
    @Service
    static class FailingModuleService {

        private final StoredFileService storedFileService;

        FailingModuleService(StoredFileService storedFileService) {
            this.storedFileService = storedFileService;
        }

        @Transactional
        public void storeAndFail(MultipartFile file, User uploader) {
            storedFileService.store(file, POLICY, uploader);
            throw new IllegalArgumentException("Regra de negócio falhou depois do upload.");
        }
    }

    private HttpResponse<String> upload(String path, String part, String fileName, String contentType, byte[] content)
            throws IOException, InterruptedException {
        return http.send(multipart(path, part, fileName, contentType, content, true), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest multipart(String path, String part, String fileName, String contentType, byte[] content, boolean auth)
            throws IOException {
        String boundary = "e2e-" + UUID.randomUUID();
        String escapedName = fileName.replace("\"", "%22");
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(("--" + boundary + "\r\n"
                + "Content-Disposition: form-data; name=\"" + part + "\"; filename=\"" + escapedName + "\"\r\n"
                + "Content-Type: " + contentType + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        body.write(content);
        body.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

        HttpRequest.Builder builder = HttpRequest.newBuilder(url(path))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .POST(HttpRequest.BodyPublishers.ofByteArray(body.toByteArray()));
        if (auth) {
            builder.header("Authorization", "Bearer " + jwtService.generateToken("admin"));
        }
        return builder.build();
    }

    private HttpResponse<byte[]> get(String path, String range) throws IOException, InterruptedException {
        HttpRequest.Builder builder = HttpRequest.newBuilder(url(path))
                .header("Authorization", "Bearer " + jwtService.generateToken("admin"));
        if (range != null) {
            builder.header("Range", range);
        }
        return http.send(builder.GET().build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    private URI url(String path) {
        return URI.create("http://localhost:" + port + "/dashboard-esg/api/e2e-storage" + path);
    }

    private static Integer idOf(String json) {
        Matcher matcher = Pattern.compile("\"id\"\\s*:\\s*(\\d+)").matcher(json);
        assertThat(matcher.find()).as(json).isTrue();
        return Integer.valueOf(matcher.group(1));
    }

    private long rows() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM stored_files", Long.class);
    }

    private long filesOnDisk() throws IOException {
        try (Stream<Path> walk = Files.walk(storageRoot)) {
            return walk.filter(Files::isRegularFile).count();
        }
    }

    private static byte[] pdf(int size) {
        byte[] bytes = new byte[size];
        Arrays.fill(bytes, (byte) ' ');
        byte[] header = "%PDF-1.7\n".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(header, 0, bytes, 0, Math.min(header.length, size));
        return bytes;
    }

    private static byte[] docx() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (String entry : List.of("[Content_Types].xml", "word/document.xml")) {
                zip.putNextEntry(new ZipEntry(entry));
                zip.write("<xml/>".getBytes(StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return out.toByteArray();
    }
}
