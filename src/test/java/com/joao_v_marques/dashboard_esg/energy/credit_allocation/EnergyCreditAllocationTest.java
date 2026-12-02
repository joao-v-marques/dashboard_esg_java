package com.joao_v_marques.dashboard_esg.energy.credit_allocation;

import com.joao_v_marques.dashboard_esg.shared.security.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Rateio de créditos (histórico por vigência) contra Postgres real (Flyway + schema V6).
// Roda só com -De2e.db.url=jdbc:postgresql://... apontando para um banco DESCARTÁVEL: o teste insere dados
@EnabledIfSystemProperty(named = "e2e.db.url", matches = ".+")
@SpringBootTest
@AutoConfigureMockMvc
class EnergyCreditAllocationTest {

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

    private int adminId;
    private int plantId;
    private int beneficiaryA;
    private int beneficiaryB;

    @BeforeEach
    void seed() {
        adminId = jdbc.queryForObject("SELECT id FROM users WHERE username = 'admin'", Integer.class);
        int plantUnit = newConsumerUnit(true);
        plantId = newPlant(plantUnit, true);
        beneficiaryA = newConsumerUnit(true);
        beneficiaryB = newConsumerUnit(true);
    }

    @Test
    void newAllocationClosesTheCurrentOne() throws Exception {
        perform(plantId, "2030-01-01", Map.of(beneficiaryA, "60", beneficiaryB, "40"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].isCurrent").value(true))
                .andExpect(jsonPath("$[0].validUntil").value(nullValue()));

        perform(plantId, "2030-07-01", Map.of(beneficiaryA, "100"))
                .andExpect(status().isCreated());

        // O rateio anterior é encerrado na véspera do novo e fica como histórico (nada apagado)
        List<Map<String, Object>> closed = jdbc.queryForList("""
                SELECT valid_until::text AS valid_until, updated_by, updated_at FROM energy_credit_allocations
                WHERE generation_plant_id = ? AND valid_from = '2030-01-01'""", plantId);
        assertThat(closed).hasSize(2).allSatisfy(row -> {
            assertThat(row.get("valid_until")).isEqualTo("2030-06-30");
            assertThat(row.get("updated_by")).isEqualTo(adminId);
            assertThat(row.get("updated_at")).isNotNull();
        });
        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM energy_credit_allocations WHERE generation_plant_id = ? AND valid_until IS NULL",
                Long.class, plantId)).isEqualTo(1);

        // Histórico: vigência mais recente primeiro
        mvc.perform(get("/api/energy-generation-plants/{id}/credit-allocations", plantId).header("Authorization", bearer()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].validFrom").value("2030-07-01"))
                .andExpect(jsonPath("$[0].isCurrent").value(true))
                .andExpect(jsonPath("$[1].validUntil").value("2030-06-30"));
    }

    @Test
    void sumAbove100Is400() throws Exception {
        perform(plantId, "2030-01-01", Map.of(beneficiaryA, "70", beneficiaryB, "30.01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("A soma dos percentuais do rateio não pode passar de 100%."));

        assertThat(allocationCount()).isZero();
    }

    @Test
    void validFromNotAfterTheCurrentIs400() throws Exception {
        perform(plantId, "2030-01-01", Map.of(beneficiaryA, "100")).andExpect(status().isCreated());

        perform(plantId, "2030-01-01", Map.of(beneficiaryB, "100"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("O início do novo rateio deve ser posterior ao início do rateio vigente."));

        assertThat(allocationCount()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT valid_until FROM energy_credit_allocations WHERE generation_plant_id = ?",
                String.class, plantId)).isNull();
    }

    @Test
    void repeatedBeneficiaryIs400() throws Exception {
        String body = """
                {"validFrom": "2030-01-01", "beneficiaries": [
                    {"consumerUnitId": %d, "percentage": 50}, {"consumerUnitId": %d, "percentage": 10}]}"""
                .formatted(beneficiaryA, beneficiaryA);

        mvc.perform(post("/api/energy-generation-plants/{id}/credit-allocations", plantId)
                        .header("Authorization", bearer()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("A mesma UC beneficiária foi informada mais de uma vez."));

        assertThat(allocationCount()).isZero();
    }

    @Test
    void inactiveBeneficiaryIs400() throws Exception {
        int inactive = newConsumerUnit(false);

        perform(plantId, "2030-01-01", Map.of(inactive, "50"))
                .andExpect(status().isBadRequest());

        assertThat(allocationCount()).isZero();
    }

    @Test
    void inactivePlantIs400() throws Exception {
        int inactivePlant = newPlant(newConsumerUnit(true), false);

        perform(inactivePlant, "2030-01-01", Map.of(beneficiaryA, "50"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void unknownPlantIs404() throws Exception {
        mvc.perform(get("/api/energy-generation-plants/{id}/credit-allocations", Integer.MAX_VALUE).header("Authorization", bearer()))
                .andExpect(status().isNotFound());
    }

    // ---------- Infra ----------

    private ResultActions perform(int plantId, String validFrom, Map<Integer, String> percentages) throws Exception {
        List<Map<String, Object>> beneficiaries = percentages.entrySet()
                .stream()
                .map(entry -> Map.<String, Object>of("consumerUnitId", entry.getKey(), "percentage", new BigDecimal(entry.getValue())))
                .toList();

        return mvc.perform(post("/api/energy-generation-plants/{id}/credit-allocations", plantId)
                .header("Authorization", bearer())
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("validFrom", validFrom, "beneficiaries", beneficiaries))));
    }

    private String bearer() {
        return "Bearer " + jwtService.generateToken("admin");
    }

    private long allocationCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM energy_credit_allocations WHERE generation_plant_id = ?", Long.class, plantId);
    }

    private int newConsumerUnit(boolean active) {
        int unitId = jdbc.queryForObject("SELECT id FROM units WHERE code = 'SEDE'", Integer.class);
        return jdbc.queryForObject("""
                INSERT INTO energy_consumer_units (unit_id, name, connection_type, meter_multiplier, is_active)
                VALUES (?, ?, 'THREE_PHASE', 1, ?) RETURNING id""", Integer.class, unitId, "UC " + UUID.randomUUID(), active);
    }

    private int newPlant(int consumerUnitId, boolean active) {
        int solarId = jdbc.queryForObject("SELECT id FROM energy_source_types WHERE code = 'SOLAR'", Integer.class);
        return jdbc.queryForObject("""
                INSERT INTO energy_generation_plants (name, code, consumer_unit_id, source_type_id, is_active)
                VALUES (?, ?, ?, ?, ?) RETURNING id""", Integer.class,
                "Usina " + UUID.randomUUID(), "T" + UUID.randomUUID().toString().substring(0, 8).toUpperCase(),
                consumerUnitId, solarId, active);
    }
}
