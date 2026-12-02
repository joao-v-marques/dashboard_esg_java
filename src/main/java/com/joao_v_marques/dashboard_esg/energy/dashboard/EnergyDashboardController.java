package com.joao_v_marques.dashboard_esg.energy.dashboard;

import com.joao_v_marques.dashboard_esg.energy.dashboard.dto.EnergyDashboardResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/energy-dashboard")
public class EnergyDashboardController {

    private final EnergyDashboardService service;

    public EnergyDashboardController(EnergyDashboardService service) {
        this.service = service;
    }

    // GET dos indicadores de energia do ano-base. Sem year assume o ano corrente
    @GetMapping
    public EnergyDashboardResponse getDashboard(@RequestParam(required = false) Integer year) {
        return service.getDashboard(year);
    }
}
