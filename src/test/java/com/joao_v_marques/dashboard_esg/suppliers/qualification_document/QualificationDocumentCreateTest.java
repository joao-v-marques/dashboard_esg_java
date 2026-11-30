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
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// POST /api/supplier-qualifications/{id}/documents contra Postgres real (Flyway + schema V5) e disco real.
// Roda só com -De2e.db.url=jdbc:postgresql://... apontando para um banco DESCARTÁVEL: o teste insere dados
@EnabledIfSystemProperty(named = "e2e.db.url", matches = ".+")
@SpringBootTest
@AutoConfigureMockMvc
class QualificationDocumentCreateTest {

    private static final byte[] PDF = "%PDF-1.7\n1 0 obj\n<<>>\nendobj\n%%EOF".getBytes(StandardCharsets.US_ASCII);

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
    private int inactiveSupplierQualificationId;

    @BeforeEach
    void seed() {
        adminId = jdbc.queryForObject("SELECT id FROM users WHERE username = 'admin'", Integer.class);
        int sectorId = jdbc.queryForObject("SELECT sector_id FROM users WHERE id = ?", Integer.class, adminId);

        qualificationId = newQualification(newSupplier(true), sectorId);
        inactiveSupplierQualificationId = newQualification(newSupplier(false), sectorId);
    }

    // ---------- Sucesso ----------

    @Test
    void createsDocumentWithFileAndReturns201() throws Exception {
        long filesBefore = filesOnDisk();

        perform(qualificationId, json(Map.of(
                "name", "  Alvará de funcionamento  ",
                "description", "Alvará municipal",
                "hasExpiry", true,
                "expiryDate", "2027-06-30",
                "isConformity", true,
                "notes", "   ")), pdf("alvara.pdf"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", containsString("/documents/")))
                .andExpect(jsonPath("$.name").value("Alvará de funcionamento"))
                .andExpect(jsonPath("$.hasExpiry").value(true))
                .andExpect(jsonPath("$.expiryDate").value("2027-06-30"))
                .andExpect(jsonPath("$.isCurrent").value(true))
                .andExpect(jsonPath("$.isConformity").value(true))
                .andExpect(jsonPath("$.notes").value(nullValue()))
                .andExpect(jsonPath("$.replacesDocumentId").value(nullValue()))
                .andExpect(jsonPath("$.insertedById").value(adminId))
                .andExpect(jsonPath("$.file.originalName").value("alvara.pdf"))
                .andExpect(jsonPath("$.file.contentType").value("application/pdf"))
                .andExpect(jsonPath("$.file.sizeBytes").value(PDF.length));

        Map<String, Object> row = jdbc.queryForMap("""
                SELECT d.qualification_id, d.is_current, f.storage_key, f.uploaded_by
                FROM qualification_documents d JOIN stored_files f ON f.id = d.file_id
                WHERE d.qualification_id = ?""", qualificationId);
        assertThat(row.get("qualification_id")).isEqualTo(qualificationId);
        assertThat(row.get("uploaded_by")).isEqualTo(adminId);
        assertThat(Files.readAllBytes(storageRoot.resolve((String) row.get("storage_key")))).isEqualTo(PDF);
        assertThat(filesOnDisk()).isEqualTo(filesBefore + 1);
    }

    @Test
    void withoutExpiryTheDateIsDiscarded() throws Exception {
        perform(qualificationId, json(Map.of(
                "name", "Contrato social", "description", "Contrato", "hasExpiry", false,
                "expiryDate", "2027-01-01", "isConformity", true)), pdf("contrato.pdf"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.hasExpiry").value(false))
                .andExpect(jsonPath("$.expiryDate").value(nullValue()));
    }

    // ---------- Recusas: nada pode chegar no banco nem no disco ----------

    @Test
    void expiryWithoutDateIs400() throws Exception {
        assertRejectedWithoutSideEffects(perform(qualificationId, json(Map.of(
                "name", "Alvará", "description", "Alvará", "hasExpiry", true, "isConformity", true)), pdf("a.pdf")), 400)
                .andExpect(jsonPath("$.message").value("Informe a data de validade do documento."));
    }

    @Test
    void missingRequiredFieldsReturnFieldErrors() throws Exception {
        assertRejectedWithoutSideEffects(perform(qualificationId, json(Map.of(
                "name", " ", "description", "Alvará")), pdf("a.pdf")), 400)
                .andExpect(jsonPath("$.fields.name").exists())
                .andExpect(jsonPath("$.fields.hasExpiry").exists())
                .andExpect(jsonPath("$.fields.isConformity").exists());
    }

    @Test
    void inactiveSupplierIs400() throws Exception {
        assertRejectedWithoutSideEffects(perform(inactiveSupplierQualificationId, validData(), pdf("a.pdf")), 400)
                .andExpect(jsonPath("$.message").value(containsString("fornecedor inativo")));
    }

    @Test
    void unknownQualificationIs404() throws Exception {
        assertRejectedWithoutSideEffects(perform(Integer.MAX_VALUE, validData(), pdf("a.pdf")), 404);
    }

    @Test
    void disguisedFileIs400() throws Exception {
        MockMultipartFile textAsPdf = new MockMultipartFile("file", "contrato.pdf", "application/pdf",
                "não sou um pdf".getBytes(StandardCharsets.UTF_8));

        assertRejectedWithoutSideEffects(perform(qualificationId, validData(), textAsPdf), 400)
                .andExpect(jsonPath("$.message").value("Tipo de arquivo não permitido para este envio."));
    }

    @Test
    void missingFilePartIs400() throws Exception {
        assertRejectedWithoutSideEffects(perform(qualificationId, validData(), null), 400)
                .andExpect(jsonPath("$.message").value("Envie o campo 'file' na requisição."));
    }

    @Test
    void missingDataPartIs400() throws Exception {
        assertRejectedWithoutSideEffects(perform(qualificationId, null, pdf("a.pdf")), 400)
                .andExpect(jsonPath("$.message").value("Envie o campo 'data' na requisição."));
    }

    @Test
    void requiresAuthentication() throws Exception {
        String path = "/api/supplier-qualifications/" + qualificationId + "/documents";
        mvc.perform(multipart(path).file(pdf("a.pdf")).file(validData()).servletPath(path))
                .andExpect(status().isUnauthorized());
    }

    // ---------- Infra ----------

    private ResultActions assertRejectedWithoutSideEffects(ResultActions result, int expectedStatus) throws Exception {
        result.andExpect(status().is(expectedStatus));
        // Nenhum documento nem arquivo pode ter sobrado do request recusado
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM qualification_documents WHERE qualification_id IN (?, ?)",
                Long.class, qualificationId, inactiveSupplierQualificationId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stored_files f WHERE NOT EXISTS " +
                "(SELECT 1 FROM qualification_documents d WHERE d.file_id = f.id)", Long.class)).isZero();
        assertThat(filesOnDisk()).isEqualTo(jdbc.queryForObject("SELECT COUNT(*) FROM stored_files", Long.class));
        return result;
    }

    private ResultActions perform(int qualificationId, MockMultipartFile data, MockMultipartFile file) throws Exception {
        MockMultipartHttpServletRequestBuilder request = multipart("/api/supplier-qualifications/{id}/documents", qualificationId);
        if (data != null) {
            request.file(data);
        }
        if (file != null) {
            request.file(file);
        }
        return mvc.perform(request.header("Authorization", "Bearer " + jwtService.generateToken("admin")));
    }

    private MockMultipartFile validData() {
        return json(Map.of("name", "Alvará", "description", "Alvará", "hasExpiry", false, "isConformity", true));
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
}
