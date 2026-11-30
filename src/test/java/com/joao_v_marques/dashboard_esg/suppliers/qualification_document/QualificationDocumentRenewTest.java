package com.joao_v_marques.dashboard_esg.suppliers.qualification_document;

import com.joao_v_marques.dashboard_esg.shared.security.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// POST /api/supplier-qualifications/{id}/documents/{documentId}/renew contra Postgres real (Flyway + schema V5) e disco real.
// Roda só com -De2e.db.url=jdbc:postgresql://... apontando para um banco DESCARTÁVEL: o teste insere dados
@EnabledIfSystemProperty(named = "e2e.db.url", matches = ".+")
@SpringBootTest
@AutoConfigureMockMvc
class QualificationDocumentRenewTest {

    private static final byte[] PDF = "%PDF-1.7\n1 0 obj\n<<>>\nendobj\n%%EOF".getBytes(StandardCharsets.US_ASCII);
    private static final LocalDate TODAY = LocalDate.now();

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

    private int adminId;
    private int qualificationId;
    private int otherQualificationId;
    private int inactiveSupplierQualificationId;

    private int expiredDocId;
    private int expiringDocId;
    private int withoutExpiryDocId;
    private int alreadyRenewedDocId;
    private int otherQualificationDocId;
    private int inactiveSupplierDocId;

    // Estado dos documentos e do storage logo após o seed: as recusas não podem alterar nada disso
    private List<Map<String, Object>> documentsBefore;
    private long storedFilesBefore;
    private long filesOnDiskBefore;

    // Cenário: ficha com documento vencido, a vencer, sem validade e já renovado; uma segunda ficha do mesmo
    // fornecedor e uma ficha de fornecedor inativo, cada uma com um documento vigente com validade
    @BeforeEach
    void seed() throws IOException {
        adminId = jdbc.queryForObject("SELECT id FROM users WHERE username = 'admin'", Integer.class);
        int sectorId = jdbc.queryForObject("SELECT sector_id FROM users WHERE id = ?", Integer.class, adminId);
        int supplierId = newSupplier(true);

        qualificationId = newQualification(supplierId, sectorId);
        otherQualificationId = newQualification(supplierId, sectorId);
        inactiveSupplierQualificationId = newQualification(newSupplier(false), sectorId);

        expiredDocId = newDocument(qualificationId, "Alvará de funcionamento", TODAY.minusDays(30), true);
        expiringDocId = newDocument(qualificationId, "Certidão negativa", TODAY.plusDays(10), true);
        withoutExpiryDocId = newDocument(qualificationId, "Contrato social", null, true);
        alreadyRenewedDocId = newDocument(qualificationId, "Licença ambiental", TODAY.minusYears(1), false);
        otherQualificationDocId = newDocument(otherQualificationId, "De outra ficha", TODAY.minusDays(1), true);
        inactiveSupplierDocId = newDocument(inactiveSupplierQualificationId, "Fornecedor inativo", TODAY.minusDays(1), true);

        documentsBefore = documentsSnapshot();
        storedFilesBefore = jdbc.queryForObject("SELECT COUNT(*) FROM stored_files", Long.class);
        filesOnDiskBefore = filesOnDisk();
    }

    // ---------- Sucesso ----------

    @Test
    void renewsExpiredDocumentKeepingTheOldOneAsHistory() throws Exception {
        LocalDate newExpiry = TODAY.plusYears(1);
        String oldStorageKey = storageKeyOf(expiredDocId);

        perform(qualificationId, expiredDocId, json(Map.of(
                "expiryDate", newExpiry.toString(),
                "isConformity", true,
                "notes", "  Renovado pela prefeitura  ")), pdf("alvara-renovado.pdf"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", allOf(
                        containsString("/api/supplier-qualifications/" + qualificationId + "/documents/"),
                        not(containsString("/renew")))))
                // Herdados do documento renovado
                .andExpect(jsonPath("$.name").value("Alvará de funcionamento"))
                .andExpect(jsonPath("$.description").value("Descrição"))
                .andExpect(jsonPath("$.hasExpiry").value(true))
                // Informados na renovação
                .andExpect(jsonPath("$.expiryDate").value(newExpiry.toString()))
                .andExpect(jsonPath("$.isConformity").value(true))
                .andExpect(jsonPath("$.notes").value("Renovado pela prefeitura"))
                .andExpect(jsonPath("$.file.originalName").value("alvara-renovado.pdf"))
                // Vínculo com o documento renovado
                .andExpect(jsonPath("$.replacesDocumentId").value(expiredDocId))
                .andExpect(jsonPath("$.isCurrent").value(true))
                .andExpect(jsonPath("$.insertedById").value(adminId))
                .andExpect(jsonPath("$.updatedById").value(nullValue()));

        // O antigo continua no banco, fora de vigência, com o mesmo arquivo e quem renovou em updated_by
        Map<String, Object> old = jdbc.queryForMap("""
                SELECT d.is_current, d.updated_by, d.updated_at, f.storage_key
                FROM qualification_documents d JOIN stored_files f ON f.id = d.file_id
                WHERE d.id = ?""", expiredDocId);
        assertThat(old.get("is_current")).isEqualTo(false);
        assertThat(old.get("updated_by")).isEqualTo(adminId);
        assertThat(old.get("updated_at")).isNotNull();
        assertThat(old.get("storage_key")).isEqualTo(oldStorageKey);
        assertThat(Files.readAllBytes(storageRoot.resolve(oldStorageKey))).isEqualTo(PDF);

        // O novo fica na mesma ficha, vigente e com o arquivo novo gravado no disco
        Map<String, Object> renewed = jdbc.queryForMap("""
                SELECT d.qualification_id, d.is_current, f.storage_key
                FROM qualification_documents d JOIN stored_files f ON f.id = d.file_id
                WHERE d.replaces_document_id = ?""", expiredDocId);
        assertThat(renewed.get("qualification_id")).isEqualTo(qualificationId);
        assertThat(renewed.get("is_current")).isEqualTo(true);
        assertThat(renewed.get("storage_key")).isNotEqualTo(oldStorageKey);
        assertThat(Files.readAllBytes(storageRoot.resolve((String) renewed.get("storage_key")))).isEqualTo(PDF);
        assertThat(filesOnDisk()).isEqualTo(filesOnDiskBefore + 1);
    }

    @Test
    void renewsBeforeExpiring() throws Exception {
        perform(qualificationId, expiringDocId, renewalData(TODAY.plusYears(1)), pdf("certidao.pdf"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.replacesDocumentId").value(expiringDocId))
                .andExpect(jsonPath("$.notes").value(nullValue()));
    }

    // Renovações sucessivas formam uma corrente: a renovação vigente também pode ser renovada
    @Test
    void renewalCanBeRenewedAgain() throws Exception {
        perform(qualificationId, expiredDocId, renewalData(TODAY.plusYears(1)), pdf("a.pdf"))
                .andExpect(status().isCreated());
        int firstRenewalId = jdbc.queryForObject(
                "SELECT id FROM qualification_documents WHERE replaces_document_id = ?", Integer.class, expiredDocId);

        perform(qualificationId, firstRenewalId, renewalData(TODAY.plusYears(2)), pdf("b.pdf"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.replacesDocumentId").value(firstRenewalId));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM qualification_documents WHERE id IN (?, ?) AND is_current",
                Long.class, expiredDocId, firstRenewalId)).isZero();
    }

    // ---------- Recusas: nada pode mudar no banco nem no disco ----------

    @Test
    void alreadyRenewedDocumentIs400() throws Exception {
        assertRejectedWithoutSideEffects(perform(qualificationId, alreadyRenewedDocId,
                renewalData(TODAY.plusYears(1)), pdf("a.pdf")), 400)
                .andExpect(jsonPath("$.message").value("Este documento já foi renovado."));
    }

    @Test
    void documentWithoutExpiryIs400() throws Exception {
        assertRejectedWithoutSideEffects(perform(qualificationId, withoutExpiryDocId,
                renewalData(TODAY.plusYears(1)), pdf("a.pdf")), 400)
                .andExpect(jsonPath("$.message").value("Somente documentos com validade podem ser renovados."));
    }

    @Test
    void sameExpiryDateIs400() throws Exception {
        assertRejectedWithoutSideEffects(perform(qualificationId, expiringDocId,
                renewalData(TODAY.plusDays(10)), pdf("a.pdf")), 400)
                .andExpect(jsonPath("$.message").value("A nova validade deve ser posterior à validade do documento renovado."));
    }

    @Test
    void earlierExpiryDateIs400() throws Exception {
        assertRejectedWithoutSideEffects(perform(qualificationId, expiringDocId,
                renewalData(TODAY.plusDays(9)), pdf("a.pdf")), 400)
                .andExpect(jsonPath("$.message").value("A nova validade deve ser posterior à validade do documento renovado."));
    }

    @Test
    void inactiveSupplierIs400() throws Exception {
        assertRejectedWithoutSideEffects(perform(inactiveSupplierQualificationId, inactiveSupplierDocId,
                renewalData(TODAY.plusYears(1)), pdf("a.pdf")), 400)
                .andExpect(jsonPath("$.message").value(containsString("fornecedor inativo")));
    }

    @Test
    void missingRequiredFieldsReturnFieldErrors() throws Exception {
        assertRejectedWithoutSideEffects(perform(qualificationId, expiredDocId,
                json(Map.of("notes", "Sem data")), pdf("a.pdf")), 400)
                .andExpect(jsonPath("$.fields.expiryDate").exists())
                .andExpect(jsonPath("$.fields.isConformity").exists());
    }

    @Test
    void disguisedFileIs400() throws Exception {
        MockMultipartFile textAsPdf = new MockMultipartFile("file", "alvara.pdf", "application/pdf",
                "não sou um pdf".getBytes(StandardCharsets.UTF_8));

        assertRejectedWithoutSideEffects(perform(qualificationId, expiredDocId,
                renewalData(TODAY.plusYears(1)), textAsPdf), 400)
                .andExpect(jsonPath("$.message").value("Tipo de arquivo não permitido para este envio."));
    }

    @Test
    void missingFilePartIs400() throws Exception {
        assertRejectedWithoutSideEffects(perform(qualificationId, expiredDocId,
                renewalData(TODAY.plusYears(1)), null), 400)
                .andExpect(jsonPath("$.message").value("Envie o campo 'file' na requisição."));
    }

    @Test
    void unknownDocumentIs404() throws Exception {
        assertRejectedWithoutSideEffects(perform(qualificationId, Integer.MAX_VALUE,
                renewalData(TODAY.plusYears(1)), pdf("a.pdf")), 404);
    }

    // O documento existe, mas em outra ficha: tratado como inexistente na ficha informada
    @Test
    void documentOfAnotherQualificationIs404() throws Exception {
        assertRejectedWithoutSideEffects(perform(qualificationId, otherQualificationDocId,
                renewalData(TODAY.plusYears(1)), pdf("a.pdf")), 404);
    }

    @Test
    void unknownQualificationIs404() throws Exception {
        assertRejectedWithoutSideEffects(perform(Integer.MAX_VALUE, expiredDocId,
                renewalData(TODAY.plusYears(1)), pdf("a.pdf")), 404);
    }

    @Test
    void requiresAuthentication() throws Exception {
        String path = "/api/supplier-qualifications/" + qualificationId + "/documents/" + expiredDocId + "/renew";
        mvc.perform(multipart(path).file(pdf("a.pdf")).file(renewalData(TODAY.plusYears(1))).servletPath(path))
                .andExpect(status().isUnauthorized());
    }

    // ---------- Infra ----------

    private ResultActions assertRejectedWithoutSideEffects(ResultActions result, int expectedStatus) throws Exception {
        result.andExpect(status().is(expectedStatus));
        // Nenhum documento novo, nenhum documento saiu de vigência e nenhum arquivo sobrou do request recusado
        assertThat(documentsSnapshot()).isEqualTo(documentsBefore);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stored_files", Long.class)).isEqualTo(storedFilesBefore);
        assertThat(filesOnDisk()).isEqualTo(filesOnDiskBefore);
        return result;
    }

    private List<Map<String, Object>> documentsSnapshot() {
        return jdbc.queryForList("""
                SELECT id, is_current, updated_by FROM qualification_documents
                WHERE qualification_id IN (?, ?, ?) ORDER BY id""",
                qualificationId, otherQualificationId, inactiveSupplierQualificationId);
    }

    private ResultActions perform(int qualificationId, int documentId, MockMultipartFile data, MockMultipartFile file) throws Exception {
        MockMultipartHttpServletRequestBuilder request = multipart(
                "/api/supplier-qualifications/{id}/documents/{documentId}/renew", qualificationId, documentId);
        if (data != null) {
            request.file(data);
        }
        if (file != null) {
            request.file(file);
        }
        return mvc.perform(request.header("Authorization", "Bearer " + jwtService.generateToken("admin")));
    }

    private static MockMultipartFile renewalData(LocalDate expiryDate) {
        return json(Map.of("expiryDate", expiryDate.toString(), "isConformity", true));
    }

    // Parte "data" como o front deve mandar: JSON com Content-Type application/json
    private static MockMultipartFile json(Map<String, Object> fields) {
        StringBuilder json = new StringBuilder("{");
        fields.forEach((key, value) -> {
            if (json.length() > 1) {
                json.append(',');
            }
            json.append('"').append(key).append("\":")
                    .append(value instanceof String ? "\"" + value + "\"" : value);
        });
        json.append('}');
        return new MockMultipartFile("data", "", MediaType.APPLICATION_JSON_VALUE, json.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static MockMultipartFile pdf(String name) {
        return new MockMultipartFile("file", name, "application/pdf", PDF);
    }

    private static long filesOnDisk() throws IOException {
        try (Stream<Path> walk = Files.walk(storageRoot)) {
            return walk.filter(Files::isRegularFile).count();
        }
    }

    private String storageKeyOf(int documentId) {
        return jdbc.queryForObject("""
                SELECT f.storage_key FROM qualification_documents d JOIN stored_files f ON f.id = d.file_id
                WHERE d.id = ?""", String.class, documentId);
    }

    private int newSupplier(boolean active) {
        int bankId = jdbc.queryForObject("SELECT id FROM banks WHERE code = '001'", Integer.class);
        int categoryId = jdbc.queryForObject(
                "INSERT INTO supply_categories (name) VALUES (?) RETURNING id", Integer.class, "Categoria " + UUID.randomUUID());
        return jdbc.queryForObject("""
                INSERT INTO suppliers (cnpj, corporate_name, state_registration, supply_category_id, phone, contact_name,
                                       email, bank_id, agency, account, inserted_by, is_active)
                VALUES (?, 'Fornecedor Teste', 'ISENTO', ?, '11999999999', 'Contato', 'a@b.com', ?, '0001', '12345-6', ?, ?)
                RETURNING id""", Integer.class,
                UUID.randomUUID().toString().replace("-", "").substring(0, 14).toUpperCase(), categoryId, bankId, adminId, active);
    }

    private int newQualification(int supplierId, int sectorId) {
        return jdbc.queryForObject("""
                INSERT INTO supplier_qualifications (supplier_id, filled_by_name, filled_by_position, filled_at, result_id,
                                                     qualified_by, sector_id, qualification_date)
                VALUES (?, 'Responsável', 'Gerente', CURRENT_DATE, 1, ?, ?, CURRENT_DATE)
                RETURNING id""", Integer.class, supplierId, adminId, sectorId);
    }

    // Documento com arquivo real no disco, para provar que a renovação preserva o arquivo antigo.
    // expiryDate null = documento sem validade
    private int newDocument(int qualificationId, String name, LocalDate expiryDate, boolean isCurrent) throws IOException {
        String storageKey = "seed/" + UUID.randomUUID();
        Path path = storageRoot.resolve(storageKey);
        Files.createDirectories(path.getParent());
        Files.write(path, PDF);

        int fileId = jdbc.queryForObject("""
                INSERT INTO stored_files (storage_key, original_name, content_type, size_bytes, uploaded_by)
                VALUES (?, ?, 'application/pdf', ?, ?) RETURNING id""", Integer.class,
                storageKey, name + ".pdf", PDF.length, adminId);

        return jdbc.queryForObject("""
                INSERT INTO qualification_documents (qualification_id, name, description, file_id, has_expiry, expiry_date,
                                                     is_current, is_conformity, inserted_by)
                VALUES (?, ?, 'Descrição', ?, ?, CAST(? AS DATE), ?, true, ?) RETURNING id""", Integer.class,
                qualificationId, name, fileId, expiryDate != null, expiryDate != null ? expiryDate.toString() : null,
                isCurrent, adminId);
    }
}
