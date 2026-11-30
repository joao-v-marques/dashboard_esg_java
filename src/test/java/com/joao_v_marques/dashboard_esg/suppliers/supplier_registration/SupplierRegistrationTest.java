package com.joao_v_marques.dashboard_esg.suppliers.supplier_registration;

import com.joao_v_marques.dashboard_esg.shared.security.JwtService;
import com.joao_v_marques.dashboard_esg.shared.storage.StoredFileService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// POST /api/suppliers/registration contra Postgres real (Flyway + schema V5) e disco real.
// Roda só com -De2e.db.url=jdbc:postgresql://... apontando para um banco DESCARTÁVEL: o teste insere dados
@EnabledIfSystemProperty(named = "e2e.db.url", matches = ".+")
@SpringBootTest
@AutoConfigureMockMvc
class SupplierRegistrationTest {

    private static final byte[] PDF = "%PDF-1.7\n1 0 obj\n<<>>\nendobj\n%%EOF".getBytes(StandardCharsets.US_ASCII);
    private static final List<String> TABLES = List.of("suppliers", "supplier_qualifications", "qualification_documents", "stored_files");

    @TempDir
    static Path storageRoot;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getProperty("e2e.db.url"));
        registry.add("spring.datasource.password", () -> System.getProperty("e2e.db.password", "e2e"));
        registry.add("app.storage.root-path", () -> storageRoot.toString());
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JwtService jwtService;

    @MockitoSpyBean
    StoredFileService storedFileService;

    private int adminId;
    private int bankId;
    private int categoryId;
    private int inactiveCategoryId;

    @BeforeEach
    void seed() {
        reset(storedFileService);
        adminId = jdbc.queryForObject("SELECT id FROM users WHERE username = 'admin'", Integer.class);
        bankId = jdbc.queryForObject("SELECT id FROM banks WHERE code = '001'", Integer.class);
        categoryId = newCategory(true);
        inactiveCategoryId = newCategory(false);
    }

    // ---------- Sucesso ----------

    @Test
    void registersSupplierQualificationAndDocumentsTogether() throws Exception {
        String cnpj = newCnpj();
        Map<String, Long> before = counts();

        perform(data(supplier(cnpj), qualification(1, null), List.of(
                        document("Contrato social", false, null),
                        document("Alvará", true, "2027-06-30"))),
                pdf("contrato.pdf"), pdf("alvara.pdf"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", containsString("/api/suppliers/")))
                .andExpect(jsonPath("$.supplier.cnpj").value(cnpj))
                .andExpect(jsonPath("$.supplier.supplyCategoryId").value(categoryId))
                .andExpect(jsonPath("$.qualification.resultId").value(1))
                .andExpect(jsonPath("$.qualification.supplierCorporateName").value("Fornecedor Cadastro"))
                .andExpect(jsonPath("$.documents.length()").value(2))
                .andExpect(jsonPath("$.documents[0].name").value("Contrato social"))
                .andExpect(jsonPath("$.documents[0].file.originalName").value("contrato.pdf"))
                .andExpect(jsonPath("$.documents[1].name").value("Alvará"))
                .andExpect(jsonPath("$.documents[1].expiryDate").value("2027-06-30"))
                .andExpect(jsonPath("$.documents[1].file.originalName").value("alvara.pdf"));

        Map<String, Long> after = counts();
        assertThat(after.get("suppliers")).isEqualTo(before.get("suppliers") + 1);
        assertThat(after.get("supplier_qualifications")).isEqualTo(before.get("supplier_qualifications") + 1);
        assertThat(after.get("qualification_documents")).isEqualTo(before.get("qualification_documents") + 2);
        assertThat(after.get("stored_files")).isEqualTo(before.get("stored_files") + 2);

        // Tudo amarrado: documentos -> ficha -> fornecedor do CNPJ enviado, arquivos no disco com os bytes enviados
        List<String> keys = jdbc.queryForList("""
                SELECT f.storage_key
                FROM suppliers s
                JOIN supplier_qualifications q ON q.supplier_id = s.id
                JOIN qualification_documents d ON d.qualification_id = q.id
                JOIN stored_files f ON f.id = d.file_id
                WHERE s.cnpj = ? AND s.inserted_by = ? AND q.qualified_by = ? AND d.inserted_by = ?""",
                String.class, cnpj, adminId, adminId, adminId);
        assertThat(keys).hasSize(2);
        for (String key : keys) {
            assertThat(Files.readAllBytes(storageRoot.resolve(key))).isEqualTo(PDF);
        }
        assertThat(filesOnDisk()).isEqualTo(filesOnDiskBefore + 2);
    }

    // ---------- Atomicidade: nada pode sobrar no banco nem no disco ----------

    @Test
    void invalidLastFileRejectsEverything() throws Exception {
        MockMultipartFile textAsPdf = new MockMultipartFile("files", "falso.pdf", "application/pdf",
                "não sou um pdf".getBytes(StandardCharsets.UTF_8));

        assertNothingPersisted(perform(data(supplier(newCnpj()), qualification(1, null), List.of(
                        document("Doc 1", false, null), document("Doc 2", false, null), document("Doc 3", false, null))),
                pdf("1.pdf"), pdf("2.pdf"), textAsPdf), 400)
                .andExpect(jsonPath("$.message").value("Documento 3: Tipo de arquivo não permitido para este envio."));
    }

    @Test
    void failureAfterFilesWereWrittenRollsBackDatabaseAndDisk() throws Exception {
        // Os 2 arquivos chegam no disco; depois do 2º upload simula uma falha no banco.
        // O rollback precisa desfazer os inserts e o StoredFileService precisa apagar os 2 arquivos
        List<Integer> calls = new ArrayList<>();
        doAnswer(invocation -> {
            calls.add(1);
            Object stored = invocation.callRealMethod();
            if (calls.size() == 2) {
                assertThat(filesOnDisk()).isEqualTo(filesOnDiskBefore + 2);
                throw new DataIntegrityViolationException("Falha simulada depois da gravação do arquivo");
            }
            return stored;
        }).when(storedFileService).store(any(), any(), any());

        assertNothingPersisted(perform(data(supplier(newCnpj()), qualification(1, null), List.of(
                        document("Doc 1", false, null), document("Doc 2", false, null))),
                pdf("1.pdf"), pdf("2.pdf")), 409);
        assertThat(calls).hasSize(2);
    }

    @Test
    void secondDocumentWithoutExpiryDateIs400() throws Exception {
        assertNothingPersisted(perform(data(supplier(newCnpj()), qualification(1, null), List.of(
                        document("Doc 1", false, null), document("Doc 2", true, null))),
                pdf("1.pdf"), pdf("2.pdf")), 400)
                .andExpect(jsonPath("$.message").value("Documento 2: Informe a data de validade do documento."));
    }

    @Test
    void filesCountDifferentFromDocumentsIs400() throws Exception {
        assertNothingPersisted(perform(data(supplier(newCnpj()), qualification(1, null), List.of(
                        document("Doc 1", false, null), document("Doc 2", false, null))),
                pdf("1.pdf")), 400)
                .andExpect(jsonPath("$.message").value("Envie um arquivo para cada documento informado."));
    }

    @Test
    void duplicatedCnpjIs409() throws Exception {
        String cnpj = newCnpj();
        jdbc.update("""
                INSERT INTO suppliers (cnpj, corporate_name, state_registration, supply_category_id, phone, contact_name,
                                       email, bank_id, agency, account, inserted_by)
                VALUES (?, 'Já cadastrado', 'ISENTO', ?, '11999999999', 'Contato', 'a@b.com', ?, '0001', '12345-6', ?)""",
                cnpj, categoryId, bankId, adminId);

        assertNothingPersisted(perform(validData(cnpj), pdf("1.pdf")), 409)
                .andExpect(jsonPath("$.message").value("Já existe um fornecedor cadastrado com este CNPJ."));
    }

    @Test
    void inactiveCategoryIs400() throws Exception {
        Map<String, Object> supplier = supplier(newCnpj());
        supplier.put("supplyCategoryId", inactiveCategoryId);

        assertNothingPersisted(perform(data(supplier, qualification(1, null), List.of(document("Doc", false, null))),
                pdf("1.pdf")), 400)
                .andExpect(jsonPath("$.message").value("A categoria de fornecimento informada está inativa."));
    }

    @Test
    void restrictedResultWithoutNotesIs400() throws Exception {
        assertNothingPersisted(perform(data(supplier(newCnpj()), qualification(2, " "), List.of(document("Doc", false, null))),
                pdf("1.pdf")), 400)
                .andExpect(jsonPath("$.message").value(containsString("Informe a observação do resultado")));
    }

    // ---------- Validação da DTO ----------

    @Test
    void nestedFieldErrorsUseThePathOfTheField() throws Exception {
        Map<String, Object> supplier = supplier(newCnpj());
        supplier.put("cnpj", "123");
        Map<String, Object> qualification = qualification(1, null);
        qualification.remove("filledAt");

        assertNothingPersisted(perform(data(supplier, qualification, List.of(document(" ", false, null))),
                pdf("1.pdf")), 400)
                .andExpect(jsonPath("$.fields['supplier.cnpj']").exists())
                .andExpect(jsonPath("$.fields['qualification.filledAt']").exists())
                .andExpect(jsonPath("$.fields['documents[0].name']").exists());
    }

    @Test
    void emptyDocumentsIs400() throws Exception {
        assertNothingPersisted(perform(data(supplier(newCnpj()), qualification(1, null), List.of()), pdf("1.pdf")), 400)
                .andExpect(jsonPath("$.fields.documents").value("Informe ao menos um documento da qualificação."));
    }

    @Test
    void moreThanTenDocumentsIs400() throws Exception {
        List<Map<String, Object>> documents = Collections.nCopies(11, document("Doc", false, null));
        MockMultipartFile[] files = Stream.generate(() -> pdf("doc.pdf")).limit(11).toArray(MockMultipartFile[]::new);

        assertNothingPersisted(perform(data(supplier(newCnpj()), qualification(1, null), documents), files), 400)
                .andExpect(jsonPath("$.fields.documents").value("Informe no máximo 10 documentos por cadastro."));
    }

    @Test
    void missingFilesPartIs400() throws Exception {
        assertNothingPersisted(perform(validData(newCnpj())), 400)
                .andExpect(jsonPath("$.message").value("Envie o campo 'files' na requisição."));
    }

    @Test
    void missingDataPartIs400() throws Exception {
        assertNothingPersisted(perform(null, pdf("1.pdf")), 400)
                .andExpect(jsonPath("$.message").value("Envie o campo 'data' na requisição."));
    }

    @Test
    void requiresAuthentication() throws Exception {
        String path = "/api/suppliers/registration";
        mvc.perform(multipart(path).file(json(validData(newCnpj()))).file(pdf("1.pdf")).servletPath(path))
                .andExpect(status().isUnauthorized());
    }

    // ---------- Infra ----------

    private Map<String, Long> countsBefore;
    private long filesOnDiskBefore;

    // O banco é compartilhado com as outras classes de teste, mas o storage (@TempDir) é desta classe:
    // por isso compara a quantidade de linhas e de arquivos antes/depois, e não uma com a outra
    private ResultActions assertNothingPersisted(ResultActions result, int expectedStatus) throws Exception {
        result.andExpect(status().is(expectedStatus));
        // Nenhuma das 4 tabelas pode ter ganhado linha, e nenhum arquivo pode ter sobrado no disco
        assertThat(counts()).isEqualTo(countsBefore);
        assertThat(filesOnDisk()).isEqualTo(filesOnDiskBefore);
        return result;
    }

    private ResultActions perform(Map<String, Object> data, MockMultipartFile... files) throws Exception {
        countsBefore = counts();
        filesOnDiskBefore = filesOnDisk();
        MockMultipartHttpServletRequestBuilder request = multipart("/api/suppliers/registration");
        if (data != null) {
            request.file(json(data));
        }
        for (MockMultipartFile file : files) {
            request.file(file);
        }
        return mvc.perform(request.header("Authorization", "Bearer " + jwtService.generateToken("admin")));
    }

    private Map<String, Long> counts() {
        return TABLES.stream().collect(Collectors.toMap(table -> table,
                table -> jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class)));
    }

    private Map<String, Object> validData(String cnpj) {
        return data(supplier(cnpj), qualification(1, null), List.of(document("Contrato social", false, null)));
    }

    private static Map<String, Object> data(Map<String, Object> supplier, Map<String, Object> qualification, List<Map<String, Object>> documents) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("supplier", supplier);
        data.put("qualification", qualification);
        data.put("documents", documents);
        return data;
    }

    private Map<String, Object> supplier(String cnpj) {
        Map<String, Object> supplier = new LinkedHashMap<>();
        supplier.put("cnpj", cnpj);
        supplier.put("corporateName", "Fornecedor Cadastro");
        supplier.put("stateRegistration", "ISENTO");
        supplier.put("supplyCategoryId", categoryId);
        supplier.put("phone", "11999999999");
        supplier.put("contactName", "Contato");
        supplier.put("email", "contato@fornecedor.com");
        supplier.put("bankId", bankId);
        supplier.put("agency", "0001");
        supplier.put("account", "12345-6");
        return supplier;
    }

    private static Map<String, Object> qualification(int resultId, String resultNotes) {
        Map<String, Object> qualification = new LinkedHashMap<>();
        qualification.put("filledByName", "Responsável");
        qualification.put("filledByPosition", "Gerente");
        qualification.put("filledAt", "2026-11-01");
        qualification.put("resultId", resultId);
        qualification.put("resultNotes", resultNotes);
        qualification.put("qualificationDate", "2026-11-10");
        return qualification;
    }

    private static Map<String, Object> document(String name, boolean hasExpiry, String expiryDate) {
        Map<String, Object> document = new LinkedHashMap<>();
        document.put("name", name);
        document.put("description", "Descrição");
        document.put("hasExpiry", hasExpiry);
        document.put("expiryDate", expiryDate);
        document.put("isConformity", true);
        return document;
    }

    // Parte "data" como o front deve mandar: JSON com Content-Type application/json
    private static MockMultipartFile json(Map<String, Object> data) {
        return new MockMultipartFile("data", "", MediaType.APPLICATION_JSON_VALUE, toJson(data).getBytes(StandardCharsets.UTF_8));
    }

    private static String toJson(Object value) {
        if (value == null) {
            return "null";
        }
        if (value instanceof String text) {
            return "\"" + text.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
        }
        if (value instanceof Map<?, ?> map) {
            return map.entrySet().stream()
                    .map(entry -> toJson(entry.getKey()) + ":" + toJson(entry.getValue()))
                    .collect(Collectors.joining(",", "{", "}"));
        }
        if (value instanceof List<?> list) {
            return list.stream().map(SupplierRegistrationTest::toJson).collect(Collectors.joining(",", "[", "]"));
        }
        return value.toString();
    }

    private static MockMultipartFile pdf(String name) {
        return new MockMultipartFile("files", name, "application/pdf", PDF);
    }

    private static long filesOnDisk() throws IOException {
        try (Stream<Path> walk = Files.walk(storageRoot)) {
            return walk.filter(Files::isRegularFile).count();
        }
    }

    private int newCategory(boolean active) {
        return jdbc.queryForObject("INSERT INTO supply_categories (name, is_active) VALUES (?, ?) RETURNING id",
                Integer.class, "Categoria " + System.nanoTime(), active);
    }

    // CNPJ numérico válido e aleatório: o banco de teste não é limpo entre execuções e a coluna é UNIQUE
    private static String newCnpj() {
        StringBuilder base = new StringBuilder();
        ThreadLocalRandom random = ThreadLocalRandom.current();
        for (int i = 0; i < 12; i++) {
            base.append(random.nextInt(10));
        }
        base.append(checkDigit(base, new int[]{5, 4, 3, 2, 9, 8, 7, 6, 5, 4, 3, 2}));
        base.append(checkDigit(base, new int[]{6, 5, 4, 3, 2, 9, 8, 7, 6, 5, 4, 3, 2}));
        return base.toString();
    }

    private static int checkDigit(CharSequence digits, int[] weights) {
        int sum = 0;
        for (int i = 0; i < weights.length; i++) {
            sum += (digits.charAt(i) - '0') * weights[i];
        }
        int rest = sum % 11;
        return rest < 2 ? 0 : 11 - rest;
    }
}
