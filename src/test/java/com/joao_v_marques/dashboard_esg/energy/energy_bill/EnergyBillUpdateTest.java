package com.joao_v_marques.dashboard_esg.energy.energy_bill;

import com.joao_v_marques.dashboard_esg.shared.security.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// PUT /api/energy-bills/{id} contra Postgres real (Flyway + schema V6) e disco real.
// Roda só com -De2e.db.url=jdbc:postgresql://... apontando para um banco DESCARTÁVEL: o teste insere dados
@EnabledIfSystemProperty(named = "e2e.db.url", matches = ".+")
@SpringBootTest
@AutoConfigureMockMvc
class EnergyBillUpdateTest {

    private static final byte[] PDF_A = "%PDF-1.7\n1 0 obj\n<<>>\nendobj\n%%EOF".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] PDF_B = "%PDF-1.7\n1 0 obj\n<</B 1>>\nendobj\n%%EOF".getBytes(StandardCharsets.US_ASCII);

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

    @Autowired
    ObjectMapper objectMapper;

    private int adminId;
    private int consumptionTypeId;
    private int compensationTypeId;
    private int lightingTypeId;
    private int consumerUnitId;
    private int plantId;

    @BeforeEach
    void seed() {
        adminId = jdbc.queryForObject("SELECT id FROM users WHERE username = 'admin'", Integer.class);
        consumptionTypeId = itemTypeId("TAXED_CONSUMPTION");
        compensationTypeId = itemTypeId("GD_COMPENSATION");
        lightingTypeId = itemTypeId("PUBLIC_LIGHTING");

        int unitId = jdbc.queryForObject("SELECT id FROM units WHERE code = 'SEDE'", Integer.class);
        consumerUnitId = jdbc.queryForObject("""
                INSERT INTO energy_consumer_units (unit_id, name, connection_type, meter_multiplier)
                VALUES (?, ?, 'THREE_PHASE', 1) RETURNING id""", Integer.class, unitId, "UC " + UUID.randomUUID());
        int solarId = jdbc.queryForObject("SELECT id FROM energy_source_types WHERE code = 'SOLAR'", Integer.class);
        plantId = jdbc.queryForObject("""
                INSERT INTO energy_generation_plants (name, code, consumer_unit_id, source_type_id)
                VALUES (?, ?, ?, ?) RETURNING id""", Integer.class,
                "Usina " + UUID.randomUUID(), "T" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(), consumerUnitId, solarId);
    }

    // O caso do flush: os itens novos repetem os pares (tipo, usina) dos antigos. Se o INSERT rodasse antes do DELETE,
    // a uq_bill_item estouraria
    @Test
    void replacesItemsKeepingTheSameTypeAndPlantPairs() throws Exception {
        int billId = create(bill("2030-03-01"), null);
        List<Integer> oldItemIds = itemIds(billId);

        Map<String, Object> data = bill("2030-03-01");
        data.put("totalAmount", new BigDecimal("230.00"));
        data.put("items", List.of(
                item(consumptionTypeId, null, "520", "420.00"),
                item(compensationTypeId, plantId, "310", "-220.00"),
                item(lightingTypeId, null, null, "30.00")));

        update(billId, data, null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.items[1].generationPlantId").value(plantId))
                .andExpect(jsonPath("$.updatedByName").exists());

        List<Map<String, Object>> items = jdbc.queryForList(
                "SELECT id, item_type_id, kwh, amount FROM energy_bill_items WHERE bill_id = ? ORDER BY id", billId);
        assertThat(items).hasSize(3);
        assertThat(items).extracting(row -> (Integer) row.get("id")).doesNotContainAnyElementsOf(oldItemIds);
        assertThat((BigDecimal) items.get(0).get("kwh")).isEqualByComparingTo("520");
        assertThat((BigDecimal) items.get(1).get("amount")).isEqualByComparingTo("-220.00");
        assertThat(items.get(2).get("kwh")).isNull();

        Map<String, Object> bill = jdbc.queryForMap("SELECT total_amount, updated_by FROM energy_bills WHERE id = ?", billId);
        assertThat((BigDecimal) bill.get("total_amount")).isEqualByComparingTo("230.00");
        assertThat(bill.get("updated_by")).isEqualTo(adminId);
    }

    @Test
    void fileOnPutReplacesThePdfAndKeepsTheOldStoredFile() throws Exception {
        int billId = create(bill("2030-03-01"), pdf("a.pdf", PDF_A));
        Integer oldFileId = fileId(billId);

        update(billId, bill("2030-03-01"), pdf("b.pdf", PDF_B))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.file.originalName").value("b.pdf"));

        assertThat(fileId(billId)).isNotEqualTo(oldFileId);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stored_files WHERE id = ?", Long.class, oldFileId)).isEqualTo(1);
        byte[] served = mvc.perform(get("/api/energy-bills/{id}/file", billId).header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(served).isEqualTo(PDF_B);
    }

    @Test
    void putWithoutFileKeepsThePdf() throws Exception {
        int billId = create(bill("2030-03-01"), pdf("a.pdf", PDF_A));
        Integer fileId = fileId(billId);

        update(billId, bill("2030-03-01"), null)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.file.originalName").value("a.pdf"));

        assertThat(fileId(billId)).isEqualTo(fileId);
    }

    @Test
    void movingToAnExistingMonthIs409() throws Exception {
        create(bill("2030-03-01"), null);
        int aprilId = create(bill("2030-04-01"), null);

        update(aprilId, bill("2030-03-10"), null).andExpect(status().isConflict());

        assertThat(jdbc.queryForObject("SELECT reference_month FROM energy_bills WHERE id = ?", String.class, aprilId))
                .isEqualTo("2030-04-01");
    }

    @Test
    void rejectedPutKeepsTheOldItems() throws Exception {
        int billId = create(bill("2030-03-01"), null);
        List<Integer> oldItemIds = itemIds(billId);

        Map<String, Object> data = bill("2030-03-01");
        data.put("items", List.of(item(compensationTypeId, null, "310", "-220.00")));

        update(billId, data, null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Item 1: Informe a usina de origem dos créditos compensados."));

        assertThat(itemIds(billId)).isEqualTo(oldItemIds);
    }

    @Test
    void unknownBillIs404() throws Exception {
        update(Integer.MAX_VALUE, bill("2030-03-01"), null).andExpect(status().isNotFound());
    }

    // ---------- Infra ----------

    private int create(Map<String, Object> data, MockMultipartFile file) throws Exception {
        MockMultipartHttpServletRequestBuilder request = multipart("/api/energy-bills");
        request.file(data(data));
        if (file != null) {
            request.file(file);
        }
        String body = mvc.perform(request.header("Authorization", bearer()))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body).get("id").asInt();
    }

    private ResultActions update(int billId, Map<String, Object> data, MockMultipartFile file) throws Exception {
        MockMultipartHttpServletRequestBuilder request = multipart(HttpMethod.PUT, "/api/energy-bills/{id}", billId);
        request.file(data(data));
        if (file != null) {
            request.file(file);
        }
        return mvc.perform(request.header("Authorization", bearer()));
    }

    private String bearer() {
        return "Bearer " + jwtService.generateToken("admin");
    }

    private Map<String, Object> bill(String referenceMonth) {
        Map<String, Object> data = new HashMap<>();
        data.put("consumerUnitId", consumerUnitId);
        data.put("referenceMonth", referenceMonth);
        data.put("meterMultiplier", new BigDecimal("40"));
        data.put("consumptionPreviousReading", new BigDecimal("1000"));
        data.put("consumptionCurrentReading", new BigDecimal("1012.5"));
        data.put("injectionPreviousReading", new BigDecimal("200"));
        data.put("injectionCurrentReading", new BigDecimal("210"));
        data.put("totalAmount", new BigDecimal("190.00"));
        data.put("items", List.of(
                item(consumptionTypeId, null, "500", "400.00"),
                item(compensationTypeId, plantId, "300", "-210.00")));
        return data;
    }

    private static Map<String, Object> item(int itemTypeId, Integer generationPlantId, String kwh, String amount) {
        Map<String, Object> item = new HashMap<>();
        item.put("itemTypeId", itemTypeId);
        item.put("generationPlantId", generationPlantId);
        item.put("kwh", kwh != null ? new BigDecimal(kwh) : null);
        item.put("amount", new BigDecimal(amount));
        return item;
    }

    private MockMultipartFile data(Map<String, Object> fields) {
        return new MockMultipartFile("data", "", MediaType.APPLICATION_JSON_VALUE, objectMapper.writeValueAsBytes(fields));
    }

    private static MockMultipartFile pdf(String name, byte[] content) {
        return new MockMultipartFile("file", name, "application/pdf", content);
    }

    private List<Integer> itemIds(int billId) {
        return jdbc.queryForList("SELECT id FROM energy_bill_items WHERE bill_id = ? ORDER BY id", Integer.class, billId);
    }

    private Integer fileId(int billId) {
        return jdbc.queryForObject("SELECT file_id FROM energy_bills WHERE id = ?", Integer.class, billId);
    }

    private int itemTypeId(String code) {
        return jdbc.queryForObject("SELECT id FROM energy_bill_item_types WHERE code = ?", Integer.class, code);
    }
}
