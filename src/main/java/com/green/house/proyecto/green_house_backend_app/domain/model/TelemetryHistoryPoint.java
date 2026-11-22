package com.green.house.proyecto.green_house_backend_app.domain.model;

import java.time.Instant;

public record TelemetryHistoryPoint(
    Instant timestamp,
    Double temperatureC,
    Double humidityPct,
    Double soilMoisturePct,
    Integer lightPwm,
    Integer fanPwm
) {}
