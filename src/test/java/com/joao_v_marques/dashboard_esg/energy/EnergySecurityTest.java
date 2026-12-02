package com.joao_v_marques.dashboard_esg.energy;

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

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// Rotas /api/energy-* só para EMPLOYEE_ENERGY e acima (MANAGER, ADMINISTRATOR pela hierarquia).
// Roda só com -De2e.db.url=jdbc:postgresql://... apontando para um banco DESCARTÁVEL: o teste insere usuários
@EnabledIfSystemProperty(named = "e2e.db.url", matches = ".+")
@SpringBootTest
@AutoConfigureMockMvc
class EnergySecurityTest {

    // Uma rota de cada controller do módulo (ids inexistentes: quem passa pela segurança recebe 404, não 403)
    private static final List<String> ROUTES = List.of(
            "/api/energy-source-types",
            "/api/energy-bill-item-types",
            "/api/energy-consumer-units",
            "/api/energy-generation-plants",
            "/api/energy-generation-plants/1/credit-allocations",
            "/api/energy-bills",
            "/api/energy-bills/2147483647/file",
            "/api/energy-generation-records",
            "/api/energy-dashboard");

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

    @Test
    void otherModuleRolesAre403() throws Exception {
        for (String role : List.of("EMPLOYEE_SUPPLIERS", "EMPLOYEE_WASTES")) {
            String token = tokenFor(role);
            for (String route : ROUTES) {
                // servletPath preenchido como o Tomcat faz: o RestAccessDeniedHandler decide JSON 403 x redirect por ele
                mvc.perform(get(route).servletPath(route).header("Authorization", "Bearer " + token))
                        .andExpect(status().isForbidden());
            }
        }
    }

    @Test
    void forbiddenUploadWritesNothing() throws Exception {
        long billsBefore = jdbc.queryForObject("SELECT COUNT(*) FROM energy_bills", Long.class);
        String path = "/api/energy-bills";
        MockMultipartFile data = new MockMultipartFile("data", "", MediaType.APPLICATION_JSON_VALUE,
                "{}".getBytes(StandardCharsets.UTF_8));

        mvc.perform(multipart(path).file(data).servletPath(path).header("Authorization", "Bearer " + tokenFor("EMPLOYEE_SUPPLIERS")))
                .andExpect(status().isForbidden());

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM energy_bills", Long.class)).isEqualTo(billsBefore);
    }

    @Test
    void energyRoleAndManagerHaveAccess() throws Exception {
        for (String role : List.of("EMPLOYEE_ENERGY", "MANAGER")) {
            String token = tokenFor(role);
            for (String route : ROUTES) {
                int status = mvc.perform(get(route).servletPath(route).header("Authorization", "Bearer " + token))
                        .andReturn().getResponse().getStatus();
                assertThat(status).as(role + " em " + route).isIn(200, 404);
            }
        }
    }

    // Usuário novo com a role informada (o JWT só carrega o username; a role vem do banco no filtro)
    private String tokenFor(String role) {
        String username = "e2e-" + UUID.randomUUID();
        int sectorId = jdbc.queryForObject("SELECT sector_id FROM users WHERE username = 'admin'", Integer.class);
        jdbc.update("""
                INSERT INTO users (username, name, password_hash, role_id, sector_id)
                VALUES (?, 'Usuário e2e', 'x', (SELECT id FROM roles WHERE name = ?), ?)""", username, role, sectorId);
        return jwtService.generateToken(username);
    }
}
