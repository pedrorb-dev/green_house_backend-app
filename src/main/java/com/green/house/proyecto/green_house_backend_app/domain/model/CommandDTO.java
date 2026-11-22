package com.green.house.proyecto.green_house_backend_app.domain.model;

import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;

@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
    @JsonSubTypes.Type(value = SetFanPwm.class, name = "SET_FAN_PWM"),
    @JsonSubTypes.Type(value = SetLightPwm.class, name = "SET_LIGHT_PWM"),
    @JsonSubTypes.Type(value = SetGateMode.class, name = "SET_GATE_MODE"),
    @JsonSubTypes.Type(value = WaterPump.class, name = "WATER_PUMP"),
    @JsonSubTypes.Type(value = SetThresholds.class, name = "SET_THRESHOLDS")
})
public sealed interface CommandDTO
    permits SetFanPwm, SetLightPwm, SetGateMode, WaterPump, SetThresholds {}
