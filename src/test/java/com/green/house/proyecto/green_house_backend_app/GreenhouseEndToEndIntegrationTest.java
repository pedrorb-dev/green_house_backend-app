package com.green.house.proyecto.green_house_backend_app;

import com.green.house.proyecto.green_house_backend_app.infrastructure.mqtt.MqttConfig;
import com.green.house.proyecto.green_house_backend_app.infrastructure.mqtt.TelemetryMqttListener;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.integration.annotation.ServiceActivator;
import org.springframework.messaging.MessageHandler;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
    "greenhouse.mqtt.enabled=false",
    "greenhouse.influx.enabled=false",
    "greenhouse.simulator.enabled=false"
})
class GreenhouseEndToEndIntegrationTest {

    private static final String VALID_TELEMETRY_JSON = """
        {
          "temperatureC": 25.4,
          "humidityPct": 60.0,
          "dhtOk": true,
          "soilMoisturePct": 62.0,
          "soilRaw": 1520,
          "photoperiodState": "DAY",
          "secondsToPhotoperiodChange": 46800,
          "proximityDistanceCm": 25,
          "gateMode": "AUTO",
          "gateOpen": false,
          "fanActive": true,
          "fanPwm": 235,
          "lightPwm": 128,
          "pumpActive": false,
          "pumpCooldownRemainingSec": 0,
          "targetMoisturePct": 65,
          "hysteresisPct": 10
        }
        """;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private TelemetryMqttListener telemetryMqttListener;

    @Test
    void fullFlowHealthTelemetryCorsAndCommandClamp() throws Exception {
        // 1. Health inicial: sin telemetría, dispositivo fuera de línea
        mockMvc.perform(get("/api/v1/health"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("UP"))
            .andExpect(jsonPath("$.deviceOnline").value(false))
            .andExpect(jsonPath("$.lastTelemetryAt").value(nullValue()));

        // 2. Inyectar una lectura válida a través del listener real
        telemetryMqttListener.onTelemetry(VALID_TELEMETRY_JSON);

        // 3. GET telemetría con Origin Expo Web: 200 + X-Device-Online + CORS la expone
        mockMvc.perform(get("/api/v1/greenhouse/telemetry")
                .header("Origin", "http://localhost:8081"))
            .andExpect(status().isOk())
            .andExpect(header().string("X-Device-Online", "true"))
            .andExpect(header().string("Access-Control-Expose-Headers", containsString("X-Device-Online")));

        // 4. Health enriquecido: online y con última telemetría
        mockMvc.perform(get("/api/v1/health"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.deviceOnline").value(true))
            .andExpect(jsonPath("$.lastTelemetryAt").isNotEmpty());

        // 5. Comando con clamp: 200 → 230 (Jackson 3 + clamp + publicación al canal)
        mockMvc.perform(post("/api/v1/greenhouse/commands")
                .contentType(APPLICATION_JSON)
                .content("{\"type\":\"SET_FAN_PWM\",\"value\":200}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.type").value("SET_FAN_PWM"))
            .andExpect(jsonPath("$.value").value(230));
    }

    /**
     * Consumidor no-op del canal outbound: con greenhouse.mqtt.enabled=false el endpoint
     * real ({@code @ServiceActivator(autoStartup="false")}) no se suscribe y, sin suscriptor,
     * el DirectChannel rechaza el envío (MqttPublishException → 502). Este suscriptor de test
     * acepta y descarta el mensaje para que el flujo real llegue hasta el canal sin broker.
     */
    @TestConfiguration
    static class NoOpOutboundConfig {
        @Bean
        @ServiceActivator(inputChannel = MqttConfig.MQTT_OUTBOUND_CHANNEL)
        MessageHandler noOpOutbound() {
            return message -> { /* MQTT deshabilitado en test: se descarta */ };
        }
    }
}
