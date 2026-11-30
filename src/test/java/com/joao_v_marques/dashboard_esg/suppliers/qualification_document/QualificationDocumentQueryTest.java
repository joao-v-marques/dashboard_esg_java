package com.joao_v_marques.dashboard_esg.suppliers.qualification_document;

import com.joao_v_marques.dashboard_esg.shared.security.JwtService;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// GET /api/supplier-qualifications/{id}/documents contra um Postgres real (Flyway + schema V5).
// Roda só com -De2e.db.url=jdbc:postgresql://... apontando para um banco DESCARTÁVEL: o teste insere dados
@EnabledIfSystemProperty(named = "e2e.db.url", matches = ".+")
@SpringBootTest(properties = "spring.jpa.properties.hibernate.generate_statistics=true")
@AutoConfigureMockMvc
class QualificationDocumentQueryTest {

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> System.getProperty("e2e.db.url"));
        registry.add("spring.datasource.password", () -> System.getProperty("e2e.db.password", "e2e"));
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    JwtService jwtService;

    @Autowired
    EntityManagerFactory entityManagerFactory;

    private int adminId;
    private int qualificationId;
    private int emptyQualificationId;
    private int originalDocId;
    private int renewedDocId;
    private int nonConformDocId;

    // Cenário: ficha com 3 documentos (original já renovado, renovação vigente, não conforme sem validade),
    // uma segunda ficha sem documentos e uma terceira com documento que NÃO pode aparecer na primeira
    @BeforeEach
    void seed() {
        adminId = jdbc.queryForObject("SELECT id FROM users WHERE username = 'admin'", Integer.class);
        int sectorId = jdbc.queryForObject("SELECT sector_id FROM users WHERE id = ?", Integer.class, adminId);
        int bankId = jdbc.queryForObject("SELECT id FROM banks WHERE code = '001'", Integer.class);
        int categoryId = jdbc.queryForObject(
                "INSERT INTO supply_categories (name) VALUES (?) RETURNING id", Integer.class, "Categoria " + UUID.randomUUID());
        int supplierId = jdbc.queryForObject("""
                INSERT INTO suppliers (cnpj, corporate_name, state_registration, supply_category_id, phone, contact_name,
                                       email, bank_id, agency, account, inserted_by)
                VALUES (?, 'Fornecedor Teste', 'ISENTO', ?, '11999999999', 'Contato', 'a@b.com', ?, '0001', '12345-6', ?)
                RETURNING id""", Integer.class,
                UUID.randomUUID().toString().replace("-", "").substring(0, 14).toUpperCase(), categoryId, bankId, adminId);

        qualificationId = newQualification(supplierId, sectorId);
        emptyQualificationId = newQualification(supplierId, sectorId);
        int otherQualificationId = newQualification(supplierId, sectorId);

        originalDocId = newDocument(qualificationId, "Alvará 2025", true, "2025-12-31", null, false, true, null);
        renewedDocId = newDocument(qualificationId, "Alvará 2026", true, "2026-12-31", originalDocId, true, true, null);
        nonConformDocId = newDocument(qualificationId, "Contrato social", false, null, null, true, false, "Falta assinatura");
        newDocument(otherQualificationId, "De outra ficha", false, null, null, true, true, null);

        // O original foi renovado: quem renovou fica em updated_by
        jdbc.update("UPDATE qualification_documents SET updated_by = ?, updated_at = NOW() WHERE id = ?", adminId, originalDocId);
    }

    @Test
    void listsOnlyTheDocumentsOfTheQualificationInInsertionOrder() throws Exception {
        perform(qualificationId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(3)))
                .andExpect(jsonPath("$[0].id").value(originalDocId))
                .andExpect(jsonPath("$[1].id").value(renewedDocId))
                .andExpect(jsonPath("$[2].id").value(nonConformDocId));
    }

    @Test
    void mapsEveryFieldIncludingNullableAssociations() throws Exception {
        perform(qualificationId)
                .andExpect(status().isOk())
                // Original: renovado (não vigente), com validade e com updatedBy
                .andExpect(jsonPath("$[0].name").value("Alvará 2025"))
                .andExpect(jsonPath("$[0].hasExpiry").value(true))
                .andExpect(jsonPath("$[0].expiryDate").value("2025-12-31"))
                .andExpect(jsonPath("$[0].isCurrent").value(false))
                .andExpect(jsonPath("$[0].replacesDocumentId").value(nullValue()))
                .andExpect(jsonPath("$[0].updatedById").value(adminId))
                // Renovação: aponta para o original e ainda não foi editada (updatedBy null)
                .andExpect(jsonPath("$[1].isCurrent").value(true))
                .andExpect(jsonPath("$[1].replacesDocumentId").value(originalDocId))
                .andExpect(jsonPath("$[1].updatedById").value(nullValue()))
                .andExpect(jsonPath("$[1].insertedByName").value("Administrador do Sistema"))
                // Arquivo: metadados públicos do StoredFile, sem a storageKey (detalhe interno do storage)
                .andExpect(jsonPath("$[1].file.id").isNumber())
                .andExpect(jsonPath("$[1].file.originalName").value("Alvará 2026.pdf"))
                .andExpect(jsonPath("$[1].file.contentType").value("application/pdf"))
                .andExpect(jsonPath("$[1].file.sizeBytes").value(1234))
                .andExpect(jsonPath("$[1].file.createdAt").isNotEmpty())
                .andExpect(jsonPath("$[1].file.storageKey").doesNotExist())
                // Não conforme: sem validade, com observação
                .andExpect(jsonPath("$[2].hasExpiry").value(false))
                .andExpect(jsonPath("$[2].expiryDate").value(nullValue()))
                .andExpect(jsonPath("$[2].isConformity").value(false))
                .andExpect(jsonPath("$[2].notes").value("Falta assinatura"));
    }

    @Test
    void qualificationWithoutDocumentsReturnsEmptyList() throws Exception {
        perform(emptyQualificationId)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$", hasSize(0)));
    }

    // Padrão do projeto (LawsuitAppealService.findAllByLawsuit): ficha inexistente é 404, não lista vazia
    @Test
    void unknownQualificationIs404() throws Exception {
        perform(Integer.MAX_VALUE)
                .andExpect(status().isNotFound());
    }

    @Test
    void nonNumericIdIs400() throws Exception {
        mvc.perform(get("/api/supplier-qualifications/abc/documents").header("Authorization", bearer()))
                .andExpect(status().isBadRequest());
    }

    // O RestAuthenticationEntryPoint decide JSON 401 x redirect pelo servletPath, que o MockMvc deixa vazio:
    // aqui ele é preenchido como o Tomcat faz (DispatcherServlet em "/")
    @Test
    void requiresAuthentication() throws Exception {
        String path = "/api/supplier-qualifications/" + qualificationId + "/documents";
        mvc.perform(get(path).servletPath(path))
                .andExpect(status().isUnauthorized());
    }

    // Escalabilidade: o número de SELECTs não pode crescer com a quantidade de documentos (N+1)
    @Test
    void doesNotIssueOneQueryPerDocument() throws Exception {
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();

        perform(emptyQualificationId); // aquece (carrega usuário do JWT etc.)
        statistics.clear();
        perform(emptyQualificationId).andExpect(status().isOk());
        long baseline = statistics.getPrepareStatementCount();

        statistics.clear();
        perform(qualificationId).andExpect(status().isOk());
        long withThreeDocuments = statistics.getPrepareStatementCount();

        System.out.printf("[qualdoc] statements: ficha vazia=%d | ficha com 3 documentos=%d%n", baseline, withThreeDocuments);
        assertThat(withThreeDocuments).isEqualTo(baseline);
    }

    private ResultActions perform(int qualificationId) throws Exception {
        return mvc.perform(get("/api/supplier-qualifications/{id}/documents", qualificationId)
                .header("Authorization", bearer()));
    }

    private String bearer() {
        return "Bearer " + jwtService.generateToken("admin");
    }

    private int newQualification(int supplierId, int sectorId) {
        return jdbc.queryForObject("""
                INSERT INTO supplier_qualifications (supplier_id, filled_by_name, filled_by_position, filled_at, result_id,
                                                     qualified_by, sector_id, qualification_date)
                VALUES (?, 'Responsável', 'Gerente', CURRENT_DATE, 1, ?, ?, CURRENT_DATE)
                RETURNING id""", Integer.class, supplierId, adminId, sectorId);
    }

    private int newDocument(int qualificationId, String name, boolean hasExpiry, String expiryDate, Integer replacesId,
                            boolean isCurrent, boolean isConformity, String notes) {
        int fileId = jdbc.queryForObject("""
                INSERT INTO stored_files (storage_key, original_name, content_type, size_bytes, uploaded_by)
                VALUES (?, ?, 'application/pdf', 1234, ?) RETURNING id""", Integer.class,
                "2026/11/" + UUID.randomUUID(), name + ".pdf", adminId);

        return jdbc.queryForObject("""
                INSERT INTO qualification_documents (qualification_id, name, description, file_id, has_expiry, expiry_date,
                                                     replaces_document_id, is_current, is_conformity, notes, inserted_by)
                VALUES (?, ?, 'Descrição', ?, ?, CAST(? AS DATE), ?, ?, ?, ?, ?) RETURNING id""", Integer.class,
                qualificationId, name, fileId, hasExpiry, expiryDate, replacesId, isCurrent, isConformity, notes, adminId);
    }
}
