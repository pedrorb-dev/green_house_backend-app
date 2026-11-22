package com.green.house.proyecto.green_house_backend_app.infrastructure.mqtt;

public class MqttPublishException extends RuntimeException {

    public MqttPublishException(String message) {
        super(message);
    }

    public MqttPublishException(String message, Throwable cause) {
        super(message, cause);
    }
}
