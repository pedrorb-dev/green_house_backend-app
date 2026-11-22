package com.green.house.proyecto.green_house_backend_app.domain.model;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GreenhouseConstantsTest {

    @Test
    void hardwareConstantsMatchContract() {
        assertAll(
            () -> assertEquals(230, GreenhouseConstants.FAN_MIN),
            () -> assertEquals(245, GreenhouseConstants.FAN_MAX),
            () -> assertEquals(0, GreenhouseConstants.LIGHT_MIN),
            () -> assertEquals(255, GreenhouseConstants.LIGHT_MAX),
            () -> assertEquals(30, GreenhouseConstants.PUMP_COOLDOWN_SEC),
            () -> assertEquals(10, GreenhouseConstants.PUMP_MAX_RUN_SEC),
            () -> assertEquals(4000, GreenhouseConstants.SOIL_RAW_DRY),
            () -> assertEquals(0, GreenhouseConstants.SOIL_RAW_WET),
            () -> assertEquals(65, GreenhouseConstants.DEFAULT_TARGET_PCT),
            () -> assertEquals(10, GreenhouseConstants.DEFAULT_HYSTERESIS_PCT),
            () -> assertEquals(13, GreenhouseConstants.DAY_HOURS),
            () -> assertEquals(11, GreenhouseConstants.NIGHT_HOURS),
            () -> assertEquals(10, GreenhouseConstants.PROXIMITY_THRESHOLD_CM),
            () -> assertEquals(45, GreenhouseConstants.OPEN_ANGLE_DEG),
            () -> assertEquals(0, GreenhouseConstants.CLOSED_ANGLE_DEG)
        );
    }

    @Test
    void isFinalAndNotInstantiable() throws Exception {
        Constructor<GreenhouseConstants> constructor = GreenhouseConstants.class.getDeclaredConstructor();

        assertTrue(Modifier.isFinal(GreenhouseConstants.class.getModifiers()));
        assertTrue(Modifier.isPrivate(constructor.getModifiers()));
    }
}
