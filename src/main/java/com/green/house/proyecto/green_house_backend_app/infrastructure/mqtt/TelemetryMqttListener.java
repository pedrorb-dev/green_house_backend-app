package com.green.house.proyecto.green_house_backend_app.infrastructure.mqtt;

import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryDTO;
import com.green.house.proyecto.green_house_backend_app.domain.port.TelemetryHistoryPort;
import com.green.house.proyecto.green_house_backend_app.domain.port.TelemetryStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.integration.annotation.ServiceActivator;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@Component
public class TelemetryMqttListener {

    private static final Logger log = LoggerFactory.getLogger(TelemetryMqttListener.class);

    private final JsonMapper jsonMapper;
    private final TelemetryStore telemetryStore;
    private final TelemetryHistoryPort telemetryHistoryPort;

    public TelemetryMqttListener(JsonMapper jsonMapper, TelemetryStore telemetryStore,
                                 TelemetryHistoryPort telemetryHistoryPort) {
        this.jsonMapper = jsonMapper;
        this.telemetryStore = telemetryStore;
        this.telemetryHistoryPort = telemetryHistoryPort;
    }

    @ServiceActivator(inputChannel = MqttConfig.MQTT_INPUT_CHANNEL)
    public void onTelemetry(String payload) {
        try {
            TelemetryDTO telemetry = jsonMapper.readValue(payload, TelemetryDTO.class);
            telemetryStore.save(telemetry);
            telemetryHistoryPort.record(telemetry);
        } catch (JacksonException e) {
            // JSON truncado/inválido del ESP32: se registra y se descarta sin romper el adaptador.
            log.warn("Descartando telemetría con JSON inválido: {}", e.getMessage());
        }
    }
}
