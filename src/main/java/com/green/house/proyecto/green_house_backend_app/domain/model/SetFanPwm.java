package com.green.house.proyecto.green_house_backend_app.domain.model;

import com.fasterxml.jackson.annotation.JsonTypeName;

@JsonTypeName("SET_FAN_PWM")
public record SetFanPwm(int value) implements CommandDTO {}
