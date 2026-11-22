package com.green.house.proyecto.green_house_backend_app.domain.model;

import com.fasterxml.jackson.annotation.JsonTypeName;

@JsonTypeName("SET_THRESHOLDS")
public record SetThresholds(int targetMoisturePct, int hysteresisPct) implements CommandDTO {}
