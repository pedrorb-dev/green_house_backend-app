package com.green.house.proyecto.green_house_backend_app.domain.model;

import com.fasterxml.jackson.annotation.JsonTypeName;
import jakarta.validation.constraints.NotNull;

@JsonTypeName("SET_GATE_MODE")
public record SetGateMode(@NotNull GateMode value) implements CommandDTO {}
