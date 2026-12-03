package com.joao_v_marques.dashboard_esg.energy.dashboard;

import com.joao_v_marques.dashboard_esg.shared.security.JwtService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// GET /api/energy-dashboard contra Postgres real (Flyway + schema V6), com um cenário pequeno de números conhecidos.
// Cada teste usa um ano só dele (2031, 2032), sem fatura de outros testes. Roda só com -De2e.db.url apontando para um banco DESCARTÁVEL
@EnabledIfSystemProperty(named = "e2e.db.url", matches = ".+")
@SpringBootTest
@AutoConfigureMockMvc
class EnergyDashboardTest {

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
    ObjectMapper objectMapper;

    // Cenário de 2031:
    //   UC A com usina solar PA; UC B com usina a diesel PB. Constante 1 em tudo.
    //   Jan: fatura A consome 100 e injeta 300, compensa 60 de PA, total 40,00
    //        fatura B consome 200 e injeta 50, compensa 40 de PB (diesel) e 20 de PA, total 105,00
    //        PA tem leitura do inversor de 500; PB não tem (usa os 50 injetados, é a única usina da UC B)
    //   Fev: fatura A consome 100 e injeta 200, sem compensação, total 70,00; PA sem inversor (usa os 200 injetados)
    //   Saldo de créditos: A informa 100 em jan e 80 em fev; B não informa
    @Test
    void aggregatesAKnownScenario() throws Exception {
        int consumption = itemTypeId("TAXED_CONSUMPTION");
        int compensation = itemTypeId("GD_COMPENSATION");
        int unitA = newConsumerUnit();
        int unitB = newConsumerUnit();
        int plantA = newPlant(unitA, "SOLAR");
        int plantB = newPlant(unitB, "DIESEL");

        createBill(unitA, "2031-01-01", "1000", "1100", "0", "300", "40.00", List.of(
                item(consumption, null, "100", "80.00"),
                item(compensation, plantA, "60", "-40.00")));
        createBill(unitB, "2031-01-01", "0", "200", "0", "50", "105.00", List.of(
                item(consumption, null, "200", "150.00"),
                item(compensation, plantB, "40", "-30.00"),
                item(compensation, plantA, "20", "-15.00")));
        createBill(unitA, "2031-02-01", "1100", "1200", "300", "500", "70.00", List.of(
                item(consumption, null, "100", "70.00")));
        jdbc.update("""
                INSERT INTO energy_generation_records (generation_plant_id, reference_month, gross_generation_kwh, inserted_by)
                VALUES (?, '2031-01-01', 500, (SELECT id FROM users WHERE username = 'admin'))""", plantA);
        setCreditBalance(unitA, "2031-01-01", "100");
        setCreditBalance(unitA, "2031-02-01", "80");

        JsonNode dashboard = dashboard(2031);

        assertThat(dashboard.get("year").asInt()).isEqualTo(2031);
        assertThat(dashboard.get("availableYears").valueStream().map(JsonNode::asInt).toList()).contains(2031);

        JsonNode totals = dashboard.get("totals");
        assertThat(totals.get("billCount").asInt()).isEqualTo(3);
        assertDecimal(totals, "consumedKwh", "400");
        assertDecimal(totals, "generatedKwh", "750");          // 500 (inversor) + 50 (fatura B) + 200 (fatura A de fev)
        assertDecimal(totals, "compensatedKwh", "120");
        assertDecimal(totals, "renewableCompensatedKwh", "80"); // 60 + 20 de PA; os 40 de PB são diesel
        assertDecimal(totals, "renewablePercentage", "20.00");  // 80 / 400
        assertDecimal(totals, "totalAmount", "215.00");
        assertDecimal(totals, "compensatedAmount", "85.00");   // 40 + 30 + 15, positivo
        assertDecimal(totals, "creditBalanceKwh", "80");       // último saldo de A; B não informou

        JsonNode months = dashboard.get("months");
        assertThat(months.size()).isEqualTo(12);

        JsonNode january = months.get(0);
        assertThat(january.get("referenceMonth").asString()).isEqualTo("2031-01-01");
        assertThat(january.get("billCount").asInt()).isEqualTo(2);
        assertDecimal(january, "consumedKwh", "300");
        assertDecimal(january, "generatedKwh", "550");
        assertDecimal(january, "compensatedKwh", "120");
        assertDecimal(january, "renewableCompensatedKwh", "80");
        assertDecimal(january, "renewablePercentage", "26.67"); // 80 / 300, HALF_UP
        assertDecimal(january, "totalAmount", "145.00");
        assertDecimal(january, "compensatedAmount", "85.00");
        assertPlant(january, plantA, "500", "INVERTER");
        assertPlant(january, plantB, "50", "BILL");

        JsonNode february = months.get(1);
        assertDecimal(february, "consumedKwh", "100");
        assertDecimal(february, "generatedKwh", "200");
        assertDecimal(february, "renewablePercentage", "0");
        assertDecimal(february, "compensatedAmount", "0");
        assertPlant(february, plantA, "200", "BILL");
        assertPlant(february, plantB, null, null);

        // Mês sem fatura: tudo zerado, sem divisão por zero
        JsonNode march = months.get(2);
        assertThat(march.get("billCount").asInt()).isZero();
        assertDecimal(march, "consumedKwh", "0");
        assertDecimal(march, "renewablePercentage", "0");
        assertPlant(march, plantA, null, null);

        JsonNode unitASummary = consumerUnit(dashboard, unitA);
        assertThat(unitASummary.get("billCount").asInt()).isEqualTo(2);
        assertDecimal(unitASummary, "consumedKwh", "200");
        assertDecimal(unitASummary, "injectedKwh", "500");
        assertDecimal(unitASummary, "compensatedKwh", "60");
        assertDecimal(unitASummary, "renewablePercentage", "30.00");
        assertDecimal(unitASummary, "totalAmount", "110.00");
        assertDecimal(unitASummary, "compensatedAmount", "40.00");
        assertDecimal(unitASummary, "creditBalanceKwh", "80");  // a fatura mais recente, não a soma

        JsonNode unitBSummary = consumerUnit(dashboard, unitB);
        assertThat(unitBSummary.get("billCount").asInt()).isEqualTo(1);
        assertDecimal(unitBSummary, "compensatedKwh", "60");
        assertDecimal(unitBSummary, "renewableCompensatedKwh", "20");
        assertDecimal(unitBSummary, "renewablePercentage", "10.00");
        assertDecimal(unitBSummary, "totalAmount", "105.00");
        assertDecimal(unitBSummary, "compensatedAmount", "45.00");
        assertThat(unitBSummary.get("creditBalanceKwh").isNull()).isTrue();
    }

    // Com duas usinas na mesma UC a fatura não diz quanto veio de cada uma: sem inversor, as duas ficam sem valor
    @Test
    void unitWithTwoPlantsHasNoBillFallback() throws Exception {
        int consumption = itemTypeId("TAXED_CONSUMPTION");
        int unit = newConsumerUnit();
        int plant1 = newPlant(unit, "SOLAR");
        int plant2 = newPlant(unit, "SOLAR");

        createBill(unit, "2032-03-01", "0", "100", "0", "100", "50.00", List.of(
                item(consumption, null, "100", "50.00")));

        JsonNode march = dashboard(2032).get("months").get(2);
        assertDecimal(march, "generatedKwh", "0");
        assertPlant(march, plant1, null, null);
        assertPlant(march, plant2, null, null);
    }

    // ---------- Infra ----------

    private JsonNode dashboard(int year) throws Exception {
        String body = mvc.perform(get("/api/energy-dashboard").param("year", String.valueOf(year)).header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(body);
    }

    private static void assertDecimal(JsonNode node, String field, String expected) {
        assertThat(node.get(field).decimalValue()).as(field).isEqualByComparingTo(expected);
    }

    private static void assertPlant(JsonNode month, int plantId, String generatedKwh, String source) {
        JsonNode plant = month.get("plants").valueStream()
                .filter(node -> node.get("plantId").asInt() == plantId)
                .findFirst()
                .orElseThrow();

        if (generatedKwh == null) {
            assertThat(plant.get("generatedKwh").isNull()).as("generatedKwh da usina " + plantId).isTrue();
        } else {
            assertDecimal(plant, "generatedKwh", generatedKwh);
        }
        if (source == null) {
            assertThat(plant.get("generationSource").isNull()).isTrue();
        } else {
            assertThat(plant.get("generationSource").asString()).isEqualTo(source);
        }
    }

    private static JsonNode consumerUnit(JsonNode dashboard, int consumerUnitId) {
        return dashboard.get("consumerUnits").valueStream()
                .filter(node -> node.get("consumerUnitId").asInt() == consumerUnitId)
                .findFirst()
                .orElseThrow();
    }

    private void createBill(int consumerUnitId, String month, String consumptionPrevious, String consumptionCurrent,
                            String injectionPrevious, String injectionCurrent, String totalAmount, List<Map<String, Object>> items) throws Exception {
        Map<String, Object> data = new HashMap<>();
        data.put("consumerUnitId", consumerUnitId);
        data.put("referenceMonth", month);
        data.put("meterMultiplier", BigDecimal.ONE);
        data.put("consumptionPreviousReading", new BigDecimal(consumptionPrevious));
        data.put("consumptionCurrentReading", new BigDecimal(consumptionCurrent));
        data.put("injectionPreviousReading", new BigDecimal(injectionPrevious));
        data.put("injectionCurrentReading", new BigDecimal(injectionCurrent));
        data.put("totalAmount", new BigDecimal(totalAmount));
        data.put("items", items);

        MockMultipartFile part = new MockMultipartFile("data", "", MediaType.APPLICATION_JSON_VALUE, objectMapper.writeValueAsBytes(data));
        mvc.perform(multipart("/api/energy-bills").file(part).header("Authorization", bearer()))
                .andExpect(status().isCreated());
    }

    private void setCreditBalance(int consumerUnitId, String month, String balance) {
        jdbc.update("UPDATE energy_bills SET credit_balance_kwh = ? WHERE consumer_unit_id = ? AND reference_month = CAST(? AS date)",
                new BigDecimal(balance), consumerUnitId, month);
    }

    private static Map<String, Object> item(int itemTypeId, Integer generationPlantId, String kwh, String amount) {
        Map<String, Object> item = new HashMap<>();
        item.put("itemTypeId", itemTypeId);
        item.put("generationPlantId", generationPlantId);
        item.put("kwh", new BigDecimal(kwh));
        item.put("amount", new BigDecimal(amount));
        return item;
    }

    private String bearer() {
        return "Bearer " + jwtService.generateToken("admin");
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

    private int newPlant(int consumerUnitId, String sourceCode) {
        return jdbc.queryForObject("""
                INSERT INTO energy_generation_plants (name, code, consumer_unit_id, source_type_id)
                VALUES (?, ?, ?, (SELECT id FROM energy_source_types WHERE code = ?)) RETURNING id""", Integer.class,
                "Usina " + UUID.randomUUID(), "T" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(),
                consumerUnitId, sourceCode);
    }
}
