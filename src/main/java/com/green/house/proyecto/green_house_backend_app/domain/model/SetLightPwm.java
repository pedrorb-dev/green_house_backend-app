package com.green.house.proyecto.green_house_backend_app.domain.model;

import com.fasterxml.jackson.annotation.JsonTypeName;

@JsonTypeName("SET_LIGHT_PWM")
public record SetLightPwm(int value) implements CommandDTO {}
