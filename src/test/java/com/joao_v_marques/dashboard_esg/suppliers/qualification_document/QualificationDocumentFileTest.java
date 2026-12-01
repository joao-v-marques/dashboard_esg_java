package com.joao_v_marques.dashboard_esg.suppliers.qualification_document;

import com.jayway.jsonpath.JsonPath;
import com.joao_v_marques.dashboard_esg.shared.security.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// GET /api/supplier-qualifications/documents (vigentes de todas as fichas) e
// GET /api/supplier-qualifications/{id}/documents/{documentId}/file contra Postgres real e disco real.
// Roda só com -De2e.db.url=jdbc:postgresql://... apontando para um banco DESCARTÁVEL: o teste insere dados
@EnabledIfSystemProperty(named = "e2e.db.url", matches = ".+")
@SpringBootTest
@AutoConfigureMockMvc
class QualificationDocumentFileTest {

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
    private int otherQualificationId;

    @BeforeEach
    void seed() {
        adminId = jdbc.queryForObject("SELECT id FROM users WHERE username = 'admin'", Integer.class);
        int sectorId = jdbc.queryForObject("SELECT sector_id FROM users WHERE id = ?", Integer.class, adminId);
        int supplierId = newSupplier();

        qualificationId = newQualification(supplierId, sectorId);
        otherQualificationId = newQualification(supplierId, sectorId);
    }

    // ---------- Documentos vigentes de todas as fichas ----------

    @Test
    void listsOnlyCurrentDocumentsWithTheirQualification() throws Exception {
        int renewedFrom = upload(qualificationId, "Alvará 2025.pdf", PDF);
        int current = upload(qualificationId, "Alvará 2026.pdf", PDF);
        int fromOther = upload(otherQualificationId, "Contrato.pdf", PDF);
        // Renovação feita direto no banco: o original sai de vigência e a renovação aponta para ele
        jdbc.update("UPDATE qualification_documents SET is_current = FALSE WHERE id = ?", renewedFrom);
        jdbc.update("UPDATE qualification_documents SET replaces_document_id = ? WHERE id = ?", renewedFrom, current);

        mvc.perform(get("/api/supplier-qualifications/documents").header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.id == %d)]", renewedFrom).isEmpty())
                .andExpect(jsonPath("$[?(@.id == %d)].qualificationId", current).value(hasItem(qualificationId)))
                .andExpect(jsonPath("$[?(@.id == %d)].replacesDocumentId", current).value(hasItem(renewedFrom)))
                .andExpect(jsonPath("$[?(@.id == %d)].qualificationId", fromOther).value(hasItem(otherQualificationId)))
                .andExpect(jsonPath("$[?(@.id == %d)].file.originalName", fromOther).value(hasItem("Contrato.pdf")));
    }

    @Test
    void documentsOfAQualificationAlsoCarryTheQualificationId() throws Exception {
        upload(qualificationId, "Alvará.pdf", PDF);

        mvc.perform(get("/api/supplier-qualifications/{id}/documents", qualificationId).header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].qualificationId").value(qualificationId));
    }

    // ---------- Arquivo do documento ----------

    @Test
    void pdfOpensInlineWithTheOriginalBytesAndName() throws Exception {
        int documentId = upload(qualificationId, "Alvará de funcionamento.pdf", PDF);

        mvc.perform(get("/api/supplier-qualifications/{qid}/documents/{id}/file", qualificationId, documentId)
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andExpect(content().bytes(PDF))
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, startsWith("inline")))
                // Nome com acento vai no filename* (RFC 5987)
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("filename*=UTF-8''Alvar%C3%A1")));
    }

    @Test
    void officeFilesAreDownloadedAsAttachment() throws Exception {
        int documentId = upload(qualificationId, "planilha.docx", docx());

        mvc.perform(get("/api/supplier-qualifications/{qid}/documents/{id}/file", qualificationId, documentId)
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, startsWith("attachment")));
    }

    @Test
    void renewedDocumentsKeepTheirFileAvailable() throws Exception {
        int documentId = upload(qualificationId, "Antigo.pdf", PDF);
        jdbc.update("UPDATE qualification_documents SET is_current = FALSE WHERE id = ?", documentId);

        mvc.perform(get("/api/supplier-qualifications/{qid}/documents/{id}/file", qualificationId, documentId)
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isOk())
                .andExpect(content().bytes(PDF));
    }

    // O documento existe, mas em outra ficha: tratado como inexistente
    @Test
    void documentOfAnotherQualificationIs404() throws Exception {
        int documentId = upload(otherQualificationId, "Contrato.pdf", PDF);

        mvc.perform(get("/api/supplier-qualifications/{qid}/documents/{id}/file", qualificationId, documentId)
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("Não foi encontrado nenhum documento com o ID informado nesta ficha."));
    }

    @Test
    void unknownDocumentIs404() throws Exception {
        mvc.perform(get("/api/supplier-qualifications/{qid}/documents/{id}/file", qualificationId, Integer.MAX_VALUE)
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isNotFound());
    }

    // O RestAuthenticationEntryPoint decide JSON 401 x redirect pelo servletPath, que o MockMvc deixa vazio
    @Test
    void requiresAuthentication() throws Exception {
        int documentId = upload(qualificationId, "Alvará.pdf", PDF);
        String filePath = "/api/supplier-qualifications/" + qualificationId + "/documents/" + documentId + "/file";
        String listPath = "/api/supplier-qualifications/documents";

        mvc.perform(get(filePath).servletPath(filePath)).andExpect(status().isUnauthorized());
        mvc.perform(get(listPath).servletPath(listPath)).andExpect(status().isUnauthorized());
    }

    // ---------- Apoio ----------

    // Envia pelo endpoint real: o arquivo vai para o disco do teste e o documento nasce vigente
    private int upload(int qualificationId, String fileName, byte[] bytes) throws Exception {
        MockMultipartFile data = new MockMultipartFile("data", "", MediaType.APPLICATION_JSON_VALUE,
                "{\"name\":\"Documento\",\"description\":\"Descrição\",\"hasExpiry\":false,\"isConformity\":true}"
                        .getBytes(StandardCharsets.UTF_8));
        MockMultipartFile file = new MockMultipartFile("file", fileName, "application/octet-stream", bytes);

        String body = mvc.perform(multipart("/api/supplier-qualifications/{id}/documents", qualificationId)
                        .file(data).file(file)
                        .header(HttpHeaders.AUTHORIZATION, bearer()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        return JsonPath.read(body, "$.id");
    }

    private String bearer() {
        return "Bearer " + jwtService.generateToken("admin");
    }

    private int newSupplier() {
        int bankId = jdbc.queryForObject("SELECT id FROM banks WHERE code = '001'", Integer.class);
        int categoryId = jdbc.queryForObject(
                "INSERT INTO supply_categories (name) VALUES (?) RETURNING id", Integer.class, "Categoria " + UUID.randomUUID());
        return jdbc.queryForObject("""
                INSERT INTO suppliers (cnpj, corporate_name, state_registration, supply_category_id, phone, contact_name,
                                       email, bank_id, agency, account, inserted_by)
                VALUES (?, 'Fornecedor Teste', 'ISENTO', ?, '11999999999', 'Contato', 'a@b.com', ?, '0001', '12345-6', ?)
                RETURNING id""", Integer.class,
                UUID.randomUUID().toString().replace("-", "").substring(0, 14).toUpperCase(), categoryId, bankId, adminId);
    }

    private int newQualification(int supplierId, int sectorId) {
        return jdbc.queryForObject("""
                INSERT INTO supplier_qualifications (supplier_id, filled_by_name, filled_by_position, filled_at, result_id,
                                                     qualified_by, sector_id, qualification_date)
                VALUES (?, 'Responsável', 'Gerente', CURRENT_DATE, 1, ?, ?, CURRENT_DATE)
                RETURNING id""", Integer.class, supplierId, adminId, sectorId);
    }

    // DOCX mínimo: zip com as entradas que o detector de tipo reconhece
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
