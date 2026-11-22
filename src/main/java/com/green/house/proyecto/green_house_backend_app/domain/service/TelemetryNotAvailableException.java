package com.green.house.proyecto.green_house_backend_app.domain.service;

public class TelemetryNotAvailableException extends RuntimeException {

    public TelemetryNotAvailableException() {
        super("No hay telemetría disponible: aún no se ha recibido ninguna lectura MQTT");
    }
}
