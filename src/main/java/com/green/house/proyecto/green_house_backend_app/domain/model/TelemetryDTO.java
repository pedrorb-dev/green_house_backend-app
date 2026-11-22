package com.green.house.proyecto.green_house_backend_app.domain.model;

public record TelemetryDTO(
    double temperatureC,
    double humidityPct,
    boolean dhtOk,
    double soilMoisturePct,
    int soilRaw,
    PhotoperiodState photoperiodState,
    int secondsToPhotoperiodChange,
    double proximityDistanceCm,
    GateMode gateMode,
    boolean gateOpen,
    boolean fanActive,
    int fanPwm,
    int lightPwm,
    boolean pumpActive,
    int pumpCooldownRemainingSec,
    int targetMoisturePct,
    int hysteresisPct
) {}
