package com.green.house.proyecto.green_house_backend_app.api.rest;

import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetrySnapshot;
import com.green.house.proyecto.green_house_backend_app.domain.port.TelemetryStore;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

@RestController
@RequestMapping("/api/v1/health")
public class HealthController {

    private final TelemetryStore telemetryStore;

    public HealthController(TelemetryStore telemetryStore) {
        this.telemetryStore = telemetryStore;
    }

    @GetMapping
    public HealthResponse health() {
        Instant lastTelemetryAt = telemetryStore.getLatestSnapshot()
            .map(TelemetrySnapshot::receivedAt)
            .orElse(null);
        return new HealthResponse(
            "UP",
            "greenhouse-backend",
            Instant.now(),
            telemetryStore.isOnline(),
            lastTelemetryAt
        );
    }
}
