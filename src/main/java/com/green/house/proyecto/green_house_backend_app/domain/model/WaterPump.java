package com.green.house.proyecto.green_house_backend_app.domain.model;

import com.fasterxml.jackson.annotation.JsonTypeName;

@JsonTypeName("WATER_PUMP")
public record WaterPump() implements CommandDTO {}
