package com.green.house.proyecto.green_house_backend_app.infrastructure.simulator;

import com.green.house.proyecto.green_house_backend_app.config.GreenhouseProperties;
import com.green.house.proyecto.green_house_backend_app.domain.model.CommandDTO;
import com.green.house.proyecto.green_house_backend_app.domain.model.GateMode;
import com.green.house.proyecto.green_house_backend_app.domain.model.GreenhouseConstants;
import com.green.house.proyecto.green_house_backend_app.domain.model.PhotoperiodState;
import com.green.house.proyecto.green_house_backend_app.domain.model.SetFanPwm;
import com.green.house.proyecto.green_house_backend_app.domain.model.SetGateMode;
import com.green.house.proyecto.green_house_backend_app.domain.model.SetLightPwm;
import com.green.house.proyecto.green_house_backend_app.domain.model.SetThresholds;
import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryDTO;
import com.green.house.proyecto.green_house_backend_app.domain.model.WaterPump;
import jakarta.annotation.PreDestroy;
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken;
import org.eclipse.paho.client.mqttv3.MqttCallback;
import org.eclipse.paho.client.mqttv3.MqttClient;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.eclipse.paho.client.mqttv3.MqttMessage;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.LocalTime;
import java.util.concurrent.ThreadLocalRandom;

public class Esp32MqttSimulator implements MqttCallback {

    private static final Logger log = LoggerFactory.getLogger(Esp32MqttSimulator.class);

    /** Horario de fotoperiodo derivado de DAY_HOURS=13 / NIGHT_HOURS=11 (06:00 → 19:00 = DAY). */
    private static final LocalTime DAY_START = LocalTime.of(6, 0);
    private static final LocalTime DAY_END = LocalTime.of(19, 0);

    private final GreenhouseProperties properties;
    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private final MqttClient client;

    // Estado del dispositivo simulado (primitivos, solo para desarrollo; sin sincronización).
    private double temperatureC = 25.4;
    private double humidityPct = 60.0;
    private double soilMoisturePct = 62.0;
    private double proximityDistanceCm = 25.0;
    private GateMode gateMode = GateMode.AUTO;
    private int fanPwm = GreenhouseConstants.FAN_MIN;
    private int lightPwm = 128;
    private int targetMoisturePct = GreenhouseConstants.DEFAULT_TARGET_PCT;
    private int hysteresisPct = GreenhouseConstants.DEFAULT_HYSTERESIS_PCT;
    private boolean pumpActive = false;
    private int pumpRunRemainingSec = 0;
    private int pumpCooldownRemainingSec = 0;

    public Esp32MqttSimulator(GreenhouseProperties properties) throws MqttException {
        this.properties = properties;
        String brokerUrl = properties.mqtt().brokerUrl();
        String clientId = properties.mqtt().clientId() + "-esp32-sim";
        this.client = new MqttClient(brokerUrl, clientId, new MemoryPersistence());

        MqttConnectOptions options = new MqttConnectOptions();
        options.setCleanSession(true);
        options.setAutomaticReconnect(true);

        client.setCallback(this);
        client.connect(options);
        client.subscribe(properties.mqtt().commandsTopic(), properties.mqtt().qos());
        log.info("Simulador ESP32 conectado a {} como '{}' y suscrito a {}",
            brokerUrl, clientId, properties.mqtt().commandsTopic());
    }

    @Scheduled(fixedRate = 2000)
    public void publishTelemetry() {
        advanceState();
        publish(properties.mqtt().telemetryTopic(), buildTelemetry());
    }

    @Override
    public void connectionLost(Throwable cause) {
        log.warn("Simulador ESP32: conexión MQTT perdida: {}", cause.getMessage());
    }

    @Override
    public void messageArrived(String topic, MqttMessage message) {
        try {
            CommandDTO command = jsonMapper.readValue(message.getPayload(), CommandDTO.class);
            applyCommand(command);
        } catch (JacksonException e) {
            log.warn("Simulador ESP32: descartando comando con JSON inválido: {}", e.getMessage());
        }
    }

    @Override
    public void deliveryComplete(IMqttDeliveryToken token) {
        // sin operación: la telemetría se publica con QoS sin confirmación explícita
    }

    @PreDestroy
    public void shutdown() throws MqttException {
        if (client.isConnected()) {
            client.disconnect();
        }
        client.close();
        log.info("Simulador ESP32 desconectado y cerrado");
    }

    // --- lógica de estado ---

    private void advanceState() {
        if (pumpCooldownRemainingSec > 0) {
            pumpCooldownRemainingSec = Math.max(0, pumpCooldownRemainingSec - 2);
        }

        if (pumpActive) {
            pumpRunRemainingSec -= 2;
            soilMoisturePct = clamp(soilMoisturePct + 1.0, 0.0, 100.0);
            if (pumpRunRemainingSec <= 0) {
                pumpActive = false;
                pumpCooldownRemainingSec = GreenhouseConstants.PUMP_COOLDOWN_SEC;
            }
        } else if (needsWatering()) {
            startWatering();
        } else {
            // el suelo se seca lentamente cuando no hay riego activo ni cooldown
            soilMoisturePct = clamp(soilMoisturePct - 0.05, 0.0, 100.0);
        }

        temperatureC = clamp(temperatureC + jitter(0.2), 15.0, 35.0);
        humidityPct = clamp(humidityPct + jitter(0.5), 30.0, 90.0);
        proximityDistanceCm = clamp(proximityDistanceCm + jitter(2.0), 2.0, 200.0);
    }

    private boolean needsWatering() {
        return soilMoisturePct < (targetMoisturePct - hysteresisPct)
            && pumpCooldownRemainingSec == 0;
    }

    private void startWatering() {
        pumpActive = true;
        pumpRunRemainingSec = GreenhouseConstants.PUMP_MAX_RUN_SEC;
        log.info("Simulador ESP32: riego automático iniciado (suelo {})", soilMoisturePct);
    }

    private TelemetryDTO buildTelemetry() {
        PhotoperiodState photoperiod = currentPhotoperiod();
        boolean fanActive = photoperiod == PhotoperiodState.DAY;
        boolean gateOpen = switch (gateMode) {
            case OPEN -> true;
            case CLOSED -> false;
            case AUTO -> proximityDistanceCm < GreenhouseConstants.PROXIMITY_THRESHOLD_CM;
        };
        int soilRaw = (int) Math.round(
            (100.0 - soilMoisturePct) / 100.0 * GreenhouseConstants.SOIL_RAW_DRY);

        return new TelemetryDTO(
            temperatureC,
            humidityPct,
            true,                                  // dhtOk
            soilMoisturePct,
            soilRaw,
            photoperiod,
            secondsToPhotoperiodChange(photoperiod),
            proximityDistanceCm,
            gateMode,
            gateOpen,
            fanActive,
            fanPwm,
            lightPwm,
            pumpActive,
            pumpCooldownRemainingSec,
            targetMoisturePct,
            hysteresisPct
        );
    }

    private void applyCommand(CommandDTO command) {
        switch (command) {
            case SetFanPwm c ->
                fanPwm = clamp(c.value(), GreenhouseConstants.FAN_MIN, GreenhouseConstants.FAN_MAX);
            case SetLightPwm c ->
                lightPwm = clamp(c.value(), GreenhouseConstants.LIGHT_MIN, GreenhouseConstants.LIGHT_MAX);
            case SetGateMode c -> {
                if (c.value() != null) {
                    gateMode = c.value();
                } else {
                    log.warn("Simulador ESP32: SET_GATE_MODE con 'value' nulo ignorado");
                }
            }
            case WaterPump c -> {
                if (pumpActive || pumpCooldownRemainingSec > 0) {
                    log.warn("Simulador ESP32: WATER_PUMP ignorado (riego activo o cooldown)");
                } else {
                    startWatering();
                }
            }
            case SetThresholds c -> {
                targetMoisturePct = c.targetMoisturePct();
                hysteresisPct = c.hysteresisPct();
            }
        }
        log.info("Simulador ESP32: comando aplicado -> {}", command);
    }

    private void publish(String topic, TelemetryDTO telemetry) {
        try {
            byte[] payload = jsonMapper.writeValueAsBytes(telemetry);
            client.publish(topic, payload, properties.mqtt().qos(), false);
        } catch (JacksonException e) {
            log.warn("Simulador ESP32: no se pudo serializar la telemetría: {}", e.getMessage());
        } catch (MqttException e) {
            log.warn("Simulador ESP32: no se pudo publicar en {}: {}", topic, e.getMessage());
        }
    }

    private PhotoperiodState currentPhotoperiod() {
        LocalTime now = LocalTime.now();
        return (now.isAfter(DAY_START) && now.isBefore(DAY_END))
            ? PhotoperiodState.DAY : PhotoperiodState.NIGHT;
    }

    private int secondsToPhotoperiodChange(PhotoperiodState current) {
        LocalTime now = LocalTime.now();
        LocalTime next = (current == PhotoperiodState.DAY) ? DAY_END : DAY_START;
        long seconds = Duration.between(now, next).getSeconds();
        if (seconds < 0) {
            seconds += Duration.ofHours(24).getSeconds(); // el cambio cruza medianoche
        }
        return (int) seconds;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private static double jitter(double amplitude) {
        return (ThreadLocalRandom.current().nextDouble() * 2 - 1) * amplitude;
    }
}
