package com.green.house.proyecto.green_house_backend_app.domain.model;

public final class GreenhouseConstants {
    private GreenhouseConstants() {} // no instanciable

    public static final int FAN_MIN = 230;
    public static final int FAN_MAX = 245;
    public static final int LIGHT_MIN = 0;
    public static final int LIGHT_MAX = 255;
    public static final int PUMP_COOLDOWN_SEC = 30;
    public static final int PUMP_MAX_RUN_SEC = 10;
    public static final int SOIL_RAW_DRY = 4000;
    public static final int SOIL_RAW_WET = 0;
    public static final int DEFAULT_TARGET_PCT = 65;
    public static final int DEFAULT_HYSTERESIS_PCT = 10;
    public static final int TARGET_MIN_PCT = 10;
    public static final int TARGET_MAX_PCT = 95;
    public static final int HYSTERESIS_MIN_PCT = 1;
    public static final int DAY_HOURS = 13;
    public static final int NIGHT_HOURS = 11;
    public static final int PROXIMITY_THRESHOLD_CM = 10;
    public static final int OPEN_ANGLE_DEG = 45;
    public static final int CLOSED_ANGLE_DEG = 0;
}
