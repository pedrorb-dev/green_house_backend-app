package com.green.house.proyecto.green_house_backend_app.domain.model;

import java.time.Instant;

public record TelemetrySnapshot(TelemetryDTO telemetry, Instant receivedAt) {}
