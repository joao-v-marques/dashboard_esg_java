package com.joao_v_marques.dashboard_esg.energy.energy_bill;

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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// POST /api/energy-bills contra Postgres real (Flyway + schema V6) e disco real.
// Roda só com -De2e.db.url=jdbc:postgresql://... apontando para um banco DESCARTÁVEL: o teste insere dados
@EnabledIfSystemProperty(named = "e2e.db.url", matches = ".+")
@SpringBootTest
@AutoConfigureMockMvc
class EnergyBillCreateTest {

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

    @Autowired
    ObjectMapper objectMapper;

    private int consumptionTypeId;
    private int compensationTypeId;
    private int unitWithPlantId;
    private int plantId;
    private int unitWithoutPlantId;
    private int unitWithFuturePlantId;
    // Banco e storage são compartilhados pelos testes da classe: as recusas comparam com o estado antes de cada teste
    private long storedFilesBefore;
    private long filesOnDiskBefore;

    @BeforeEach
    void seed() throws IOException {
        storedFilesBefore = jdbc.queryForObject("SELECT COUNT(*) FROM stored_files", Long.class);
        filesOnDiskBefore = filesOnDisk();

        consumptionTypeId = itemTypeId("TAXED_CONSUMPTION");
        compensationTypeId = itemTypeId("GD_COMPENSATION");

        unitWithPlantId = newConsumerUnit();
        plantId = newPlant(unitWithPlantId, null);
        unitWithoutPlantId = newConsumerUnit();
        // Usina inaugurada no meio de junho/2030: maio não tem injeção, junho já tem
        unitWithFuturePlantId = newConsumerUnit();
        newPlant(unitWithFuturePlantId, LocalDate.of(2030, 6, 15));
    }

    // ---------- Sucesso ----------

    @Test
    void computesKwhFromReadingsAndNormalizesMonth() throws Exception {
        perform(validBill(unitWithPlantId, "2030-03-15"), null)
                .andExpect(status().isCreated())
                .andExpect(header().string("Location", containsString("/api/energy-bills/")))
                .andExpect(jsonPath("$.referenceMonth").value("2030-03-01"))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[1].generationPlantId").value(plantId))
                .andExpect(jsonPath("$.file").value(nullValue()));

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT consumed_kwh, injected_kwh, file_id FROM energy_bills WHERE consumer_unit_id = ?", unitWithPlantId);
        // (1012.5 - 1000) x 40 = 500 e (210.255 - 200) x 40 = 410.2
        assertThat((BigDecimal) row.get("consumed_kwh")).isEqualByComparingTo("500");
        assertThat((BigDecimal) row.get("injected_kwh")).isEqualByComparingTo("410.2");
        assertThat(row.get("file_id")).isNull();
    }

    @Test
    void informedKwhOverridesTheReadings() throws Exception {
        Map<String, Object> data = validBill(unitWithPlantId, "2030-03-01");
        data.put("consumedKwh", new BigDecimal("480.5"));
        data.put("injectedKwh", new BigDecimal("100"));

        perform(data, null).andExpect(status().isCreated());

        Map<String, Object> row = jdbc.queryForMap(
                "SELECT consumed_kwh, injected_kwh FROM energy_bills WHERE consumer_unit_id = ?", unitWithPlantId);
        assertThat((BigDecimal) row.get("consumed_kwh")).isEqualByComparingTo("480.5");
        assertThat((BigDecimal) row.get("injected_kwh")).isEqualByComparingTo("100");
    }

    @Test
    void plantCommissionedAfterTheMonthDispensesInjection() throws Exception {
        perform(billWithoutInjection(unitWithFuturePlantId, "2030-05-01"), null)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.injectedKwh").value(nullValue()));

        perform(billWithoutInjection(unitWithFuturePlantId, "2030-06-01"), null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(containsString("informe as leituras de injeção")));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM energy_bills WHERE consumer_unit_id = ?", Long.class, unitWithFuturePlantId)).isEqualTo(1);
    }

    @Test
    void storesPdfAndServesIt() throws Exception {
        String body = perform(validBill(unitWithPlantId, "2030-03-01"), pdf("fatura.pdf"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.file.originalName").value("fatura.pdf"))
                .andExpect(jsonPath("$.file.contentType").value("application/pdf"))
                .andReturn().getResponse().getContentAsString();
        int billId = objectMapper.readTree(body).get("id").asInt();

        byte[] served = mvc.perform(get("/api/energy-bills/{id}/file", billId).header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", containsString("inline")))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(served).isEqualTo(PDF);
        assertThat(filesOnDisk()).isEqualTo(filesOnDiskBefore + 1);
    }

    @Test
    void billWithoutPdfReturns404OnFile() throws Exception {
        String body = perform(validBill(unitWithPlantId, "2030-03-01"), null)
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        int billId = objectMapper.readTree(body).get("id").asInt();

        mvc.perform(get("/api/energy-bills/{id}/file", billId).header("Authorization", bearer()))
                .andExpect(status().isNotFound());
    }

    // A lista (planilha do controle) traz as leituras e o kWh compensado somado dos itens
    @Test
    void listBringsReadingsAndCompensatedKwh() throws Exception {
        String created = perform(validBill(unitWithPlantId, "2030-03-01"), null)
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        int billId = objectMapper.readTree(created).get("id").asInt();

        String list = mvc.perform(get("/api/energy-bills").header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode row = objectMapper.readTree(list).valueStream()
                .filter(node -> node.get("id").asInt() == billId)
                .findFirst().orElseThrow();

        assertThat(row.get("compensatedKwh").decimalValue()).isEqualByComparingTo("300");
        assertThat(row.get("consumptionPreviousReading").decimalValue()).isEqualByComparingTo("1000");
        assertThat(row.get("injectionCurrentReading").decimalValue()).isEqualByComparingTo("210.255");
        assertThat(row.get("meterMultiplier").decimalValue()).isEqualByComparingTo("40");
    }

    // A constante da UC é a sugestão para a próxima fatura: só a competência mais recente atualiza
    @Test
    void onlyTheLatestMonthUpdatesTheUnitMultiplier() throws Exception {
        perform(validBill(unitWithPlantId, "2030-05-01"), null).andExpect(status().isCreated());
        assertThat(unitMultiplier(unitWithPlantId)).isEqualByComparingTo("40");

        Map<String, Object> older = validBill(unitWithPlantId, "2030-03-01");
        older.put("meterMultiplier", new BigDecimal("80"));
        perform(older, null).andExpect(status().isCreated());
        assertThat(unitMultiplier(unitWithPlantId)).isEqualByComparingTo("40");
    }

    // ---------- Recusas: nada pode chegar no banco nem no disco ----------

    @Test
    void duplicatedMonthIs409() throws Exception {
        perform(validBill(unitWithPlantId, "2030-03-01"), null).andExpect(status().isCreated());

        perform(validBill(unitWithPlantId, "2030-03-20"), pdf("a.pdf"))
                .andExpect(status().isConflict());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM energy_bills WHERE consumer_unit_id = ?", Long.class, unitWithPlantId)).isEqualTo(1);
        assertThat(filesOnDisk()).isEqualTo(filesOnDiskBefore);
    }

    @Test
    void currentReadingLowerThanPreviousIs400() throws Exception {
        Map<String, Object> data = validBill(unitWithPlantId, "2030-03-01");
        data.put("consumptionCurrentReading", new BigDecimal("999"));

        assertRejectedWithoutSideEffects(perform(data, pdf("a.pdf")), 400)
                .andExpect(jsonPath("$.message").value("A leitura atual de consumo não pode ser menor que a anterior."));
    }

    @Test
    void onlyOneInjectionReadingIs400() throws Exception {
        Map<String, Object> data = validBill(unitWithPlantId, "2030-03-01");
        data.remove("injectionCurrentReading");

        assertRejectedWithoutSideEffects(perform(data, null), 400)
                .andExpect(jsonPath("$.message").value("Informe as duas leituras de injeção (anterior e atual) ou nenhuma."));
    }

    @Test
    void unitWithPlantRequiresInjectionReadings() throws Exception {
        assertRejectedWithoutSideEffects(perform(billWithoutInjection(unitWithPlantId, "2030-03-01"), null), 400)
                .andExpect(jsonPath("$.message").value(containsString("informe as leituras de injeção")));
    }

    @Test
    void unitWithoutPlantRejectsInjectionReadings() throws Exception {
        Map<String, Object> data = validBill(unitWithoutPlantId, "2030-03-01");
        data.put("items", List.of(item(consumptionTypeId, null, "500", "400.00")));

        assertRejectedWithoutSideEffects(perform(data, null), 400)
                .andExpect(jsonPath("$.message").value(containsString("não informe leituras de injeção")));
    }

    @Test
    void compensationWithoutPlantIs400WithPosition() throws Exception {
        Map<String, Object> data = validBill(unitWithPlantId, "2030-03-01");
        data.put("items", List.of(
                item(consumptionTypeId, null, "500", "400.00"),
                item(compensationTypeId, null, "300", "-210.00")));

        assertRejectedWithoutSideEffects(perform(data, pdf("a.pdf")), 400)
                .andExpect(jsonPath("$.message").value("Item 2: Informe a usina de origem dos créditos compensados."));
    }

    @Test
    void positiveCompensationAmountIs400() throws Exception {
        Map<String, Object> data = validBill(unitWithPlantId, "2030-03-01");
        data.put("items", List.of(item(compensationTypeId, plantId, "300", "210.00")));

        assertRejectedWithoutSideEffects(perform(data, null), 400)
                .andExpect(jsonPath("$.message").value("Item 1: O valor de um item de compensação deve ser zero ou negativo."));
    }

    @Test
    void plantOnNonCompensationItemIs400() throws Exception {
        Map<String, Object> data = validBill(unitWithPlantId, "2030-03-01");
        data.put("items", List.of(item(consumptionTypeId, plantId, "500", "400.00")));

        assertRejectedWithoutSideEffects(perform(data, null), 400)
                .andExpect(jsonPath("$.message").value("Item 1: Só itens de compensação têm usina de origem."));
    }

    @Test
    void repeatedTypeAndPlantIs400() throws Exception {
        Map<String, Object> data = validBill(unitWithPlantId, "2030-03-01");
        data.put("items", List.of(
                item(compensationTypeId, plantId, "300", "-210.00"),
                item(compensationTypeId, plantId, "10", "-7.00")));

        assertRejectedWithoutSideEffects(perform(data, null), 400)
                .andExpect(jsonPath("$.message").value("Item 2: Este tipo de item já foi informado para esta usina."));
    }

    @Test
    void emptyItemsReturnFieldError() throws Exception {
        Map<String, Object> data = validBill(unitWithPlantId, "2030-03-01");
        data.put("items", List.of());

        assertRejectedWithoutSideEffects(perform(data, null), 400)
                .andExpect(jsonPath("$.fields.items").exists());
    }

    @Test
    void disguisedPdfIs400() throws Exception {
        MockMultipartFile textAsPdf = new MockMultipartFile("file", "fatura.pdf", "application/pdf",
                "não sou um pdf".getBytes(StandardCharsets.UTF_8));

        assertRejectedWithoutSideEffects(perform(validBill(unitWithPlantId, "2030-03-01"), textAsPdf), 400)
                .andExpect(jsonPath("$.message").value("Tipo de arquivo não permitido para este envio."));
    }

    @Test
    void missingDataPartIs400() throws Exception {
        assertRejectedWithoutSideEffects(perform(null, pdf("a.pdf")), 400)
                .andExpect(jsonPath("$.message").value("Envie o campo 'data' na requisição."));
    }

    @Test
    void requiresAuthentication() throws Exception {
        String path = "/api/energy-bills";
        mvc.perform(multipart(path).file(data(validBill(unitWithPlantId, "2030-03-01"))).servletPath(path))
                .andExpect(status().isUnauthorized());
    }

    // ---------- Infra ----------

    private ResultActions assertRejectedWithoutSideEffects(ResultActions result, int expectedStatus) throws Exception {
        result.andExpect(status().is(expectedStatus));
        // Nenhuma fatura recusada pode ter sobrado, nem arquivo solto no banco ou no disco
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM energy_bills WHERE consumer_unit_id IN (?, ?, ?)",
                Long.class, unitWithPlantId, unitWithoutPlantId, unitWithFuturePlantId)).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM stored_files", Long.class)).isEqualTo(storedFilesBefore);
        assertThat(filesOnDisk()).isEqualTo(filesOnDiskBefore);
        return result;
    }

    private ResultActions perform(Map<String, Object> data, MockMultipartFile file) throws Exception {
        MockMultipartHttpServletRequestBuilder request = multipart("/api/energy-bills");
        if (data != null) {
            request.file(data(data));
        }
        if (file != null) {
            request.file(file);
        }
        return mvc.perform(request.header("Authorization", bearer()));
    }

    private String bearer() {
        return "Bearer " + jwtService.generateToken("admin");
    }

    // Fatura válida de UC com usina: multiplicador 40, leituras de consumo e injeção, um item de consumo e um de compensação
    private Map<String, Object> validBill(int consumerUnitId, String referenceMonth) {
        Map<String, Object> data = new HashMap<>();
        data.put("consumerUnitId", consumerUnitId);
        data.put("referenceMonth", referenceMonth);
        data.put("dueDate", "2030-04-10");
        data.put("meterMultiplier", new BigDecimal("40"));
        data.put("consumptionPreviousReading", new BigDecimal("1000"));
        data.put("consumptionCurrentReading", new BigDecimal("1012.5"));
        data.put("injectionPreviousReading", new BigDecimal("200"));
        data.put("injectionCurrentReading", new BigDecimal("210.255"));
        data.put("creditBalanceKwh", new BigDecimal("1500"));
        data.put("totalAmount", new BigDecimal("190.00"));
        data.put("items", List.of(
                item(consumptionTypeId, null, "500", "400.00"),
                item(compensationTypeId, plantId, "300", "-210.00")));
        return data;
    }

    private Map<String, Object> billWithoutInjection(int consumerUnitId, String referenceMonth) {
        Map<String, Object> data = validBill(consumerUnitId, referenceMonth);
        data.remove("injectionPreviousReading");
        data.remove("injectionCurrentReading");
        data.put("items", List.of(item(consumptionTypeId, null, "500", "400.00")));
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

    // Parte "data" como o front deve mandar: JSON com Content-Type application/json
    private MockMultipartFile data(Map<String, Object> fields) {
        return new MockMultipartFile("data", "", MediaType.APPLICATION_JSON_VALUE, objectMapper.writeValueAsBytes(fields));
    }

    private static MockMultipartFile pdf(String name) {
        return new MockMultipartFile("file", name, "application/pdf", PDF);
    }

    private static long filesOnDisk() throws IOException {
        try (Stream<Path> walk = Files.walk(storageRoot)) {
            return walk.filter(Files::isRegularFile).count();
        }
    }

    private BigDecimal unitMultiplier(int consumerUnitId) {
        return jdbc.queryForObject("SELECT meter_multiplier FROM energy_consumer_units WHERE id = ?", BigDecimal.class, consumerUnitId);
    }

    private int itemTypeId(String code) {
        return jdbc.queryForObject("SELECT id FROM energy_bill_item_types WHERE code = ?", Integer.class, code);
    }

    private int newConsumerUnit() {
        int unitId = jdbc.queryForObject("SELECT id FROM units WHERE code = 'SEDE'", Integer.class);
        return jdbc.queryForObject("""
                INSERT INTO energy_consumer_units (unit_id, name, connection_type, meter_multiplier)
                VALUES (?, ?, 'THREE_PHASE', 1) RETURNING id""", Integer.class, unitId, "UC " + UUID.randomUUID());
    }

    private int newPlant(int consumerUnitId, LocalDate commissioningDate) {
        int solarId = jdbc.queryForObject("SELECT id FROM energy_source_types WHERE code = 'SOLAR'", Integer.class);
        return jdbc.queryForObject("""
                INSERT INTO energy_generation_plants (name, code, consumer_unit_id, source_type_id, commissioning_date)
                VALUES (?, ?, ?, ?, ?) RETURNING id""", Integer.class,
                "Usina " + UUID.randomUUID(), "T" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(),
                consumerUnitId, solarId, commissioningDate);
    }
}
