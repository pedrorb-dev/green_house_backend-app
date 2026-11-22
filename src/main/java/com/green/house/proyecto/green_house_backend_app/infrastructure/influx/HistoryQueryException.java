package com.green.house.proyecto.green_house_backend_app.infrastructure.influx;

public class HistoryQueryException extends RuntimeException {

    public HistoryQueryException(String message, Throwable cause) {
        super(message, cause);
    }
}
