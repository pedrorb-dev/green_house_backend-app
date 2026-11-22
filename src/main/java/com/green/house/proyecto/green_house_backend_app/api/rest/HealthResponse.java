package com.green.house.proyecto.green_house_backend_app.api.rest;

import java.time.Instant;

public record HealthResponse(
    String status,
    String service,
    Instant timestamp,
    boolean deviceOnline,
    Instant lastTelemetryAt
) {}
