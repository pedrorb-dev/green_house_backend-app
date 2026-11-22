# SPEC 05 — Ajuste CORS, Health enriquecido, simulador MQTT de ESP32 y test de integración E2E

> **Estado:** Implementado
> **Fecha:** 2026-11-22
> **Objetivo:** Exponer la cabecera `X-Device-Online` al cliente Expo Web vía CORS, enriquecer `GET /api/v1/health` con `deviceOnline` y `lastTelemetryAt`, añadir un simulador MQTT opcional del ESP32 (apagado por defecto) para desarrollo sin hardware y cubrir el flujo real de extremo a extremo con un test de integración de contexto completo.

## Alcance

**Dentro:**

- `.exposedHeaders("X-Device-Online")` en `CorsConfig` para que Expo Web (`http://localhost:8081`/`8082`) pueda leer desde el navegador la cabecera `X-Device-Online` de `GET /api/v1/greenhouse/telemetry`.
- `HealthResponse` ampliado con `deviceOnline` (`boolean`) y `lastTelemetryAt` (`Instant`, anulable), e inyección de `TelemetryStore` en `HealthController` para diagnosticar conectividad del ESP32 desde `GET /api/v1/health`.
- Bloque `greenhouse.simulator.enabled` (`boolean`, default `false`) en `GreenhouseProperties` + `application.yml`.
- Paquete `infrastructure.simulator` con `SimulatorConfig` (`@EnableScheduling` condicionada) y `Esp32MqttSimulator` (cliente Paho v3 `MqttClient` con publicación periódica y recepción de comandos).
- Test de integración `GreenhouseEndToEndIntegrationTest` (`@SpringBootTest` + `@AutoConfigureMockMvc`) que ejercita el flujo real entre capas.
- Actualización de la aridad del record `GreenhouseProperties` en los tres tests unitarios que lo construyen manualmente.
- Documentación del checklist de conexión HTTP para el cliente y de la prueba manual E2E con Docker + simulador.

**Fuera de alcance:**

- Modificación del código fuente del frontend React Native (`api.service.ts`) → solo se documenta el checklist final de conexión HTTP.
- Desarrollo del firmware C++ del ESP32 físico → fase posterior de hardware.
- Autenticación/ACL en Mosquitto (`allow_anonymous true` se mantiene para desarrollo).
- Tests unitarios dedicados del simulador (la cobertura queda en el test E2E y en la prueba manual).

## Arquitectura y contratos

### Estructura de archivos

Paquete base real: `com.green.house.proyecto.green_house_backend_app`.

```text
src/main/java/com/green/house/proyecto/green_house_backend_app/
├── config/
│   ├── GreenhouseProperties.java            # MODIFICADO — +record Simulator(boolean enabled)
│   └── CorsConfig.java                      # MODIFICADO — +.exposedHeaders("X-Device-Online")
├── api/
│   └── rest/
│       ├── HealthController.java            # MODIFICADO — inyecta TelemetryStore + health enriquecido
│       └── HealthResponse.java              # MODIFICADO — +deviceOnline, +lastTelemetryAt
├── infrastructure/
│   └── simulator/                           # NUEVO — paquete
│       ├── SimulatorConfig.java             # NUEVO — @Configuration @EnableScheduling condicional
│       └── Esp32MqttSimulator.java          # NUEVO — cliente Paho v3 + @Scheduled + callback de comandos
src/main/resources/application.yml           # MODIFICADO — +bloque greenhouse.simulator.*
src/test/java/.../GreenhouseEndToEndIntegrationTest.java                 # NUEVO — test E2E de contexto completo
src/test/java/.../infrastructure/memory/InMemoryTelemetryStoreTest.java  # MODIFICADO — constructor a aridad 4
src/test/java/.../infrastructure/mqtt/TelemetryMqttListenerTest.java     # MODIFICADO — constructor a aridad 4
src/test/java/.../infrastructure/influx/InfluxTelemetryHistoryAdapterTest.java # MODIFICADO — constructor a aridad 4
```

No hay cambios en `pom.xml`: el cliente Paho v3 (`org.eclipse.paho.client.mqttv3:1.2.5`) ya está declarado desde SPEC 02, y `@EnableScheduling`/`@Scheduled` forman parte del núcleo de Spring (no requieren dependencia nueva).

### `CorsConfig` (modificado)

```java
package com.green.house.proyecto.green_house_backend_app.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class CorsConfig implements WebMvcConfigurer {
    private final GreenhouseProperties properties;

    public CorsConfig(GreenhouseProperties properties) {
        this.properties = properties;
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/**")
            .allowedOriginPatterns(properties.cors().allowedOriginPatterns().toArray(String[]::new))
            .allowedMethods("GET", "POST", "OPTIONS")
            .allowedHeaders("*")
            .exposedHeaders("X-Device-Online")
            .allowCredentials(true);
    }
}
```

Sin `exposedHeaders("X-Device-Online")`, el navegador no expone esa cabecera al JavaScript de Expo Web aunque el backend la envíe. Se expone **solo** esa cabecera, no `*`, para no abrir más superficie de la necesaria.

### `HealthResponse` (modificado)

```java
package com.green.house.proyecto.green_house_backend_app.api.rest;

import java.time.Instant;

public record HealthResponse(
    String status,
    String service,
    Instant timestamp,
    boolean deviceOnline,
    Instant lastTelemetryAt
) {}
```

`deviceOnline` es primitivo (`boolean`) y `lastTelemetryAt` es anulable a propósito: `null` significa "aún no se ha recibido ninguna lectura", distinto de "hay lectura pero está stale" (`deviceOnline=false` con `lastTelemetryAt != null`). El campo `timestamp` serializa como ISO-8601 (módulo Java 8 ya registrado por `spring-boot-starter-webmvc`); `lastTelemetryAt` nulo serializa como `null` (Jackson no está configurado con `NON_NULL`).

### `HealthController` (modificado)

```java
package com.green.house.proyecto.green_house_backend_app.api.rest;

import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetrySnapshot;
import com.green.house.proyecto.green_house_backend_app.domain.port.TelemetryStore;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

@RestController
@RequestMapping("/api/v1/health")
public class HealthController {

    private final TelemetryStore telemetryStore;

    public HealthController(TelemetryStore telemetryStore) {
        this.telemetryStore = telemetryStore;
    }

    @GetMapping
    public HealthResponse health() {
        Instant lastTelemetryAt = telemetryStore.getLatestSnapshot()
            .map(TelemetrySnapshot::receivedAt)
            .orElse(null);
        return new HealthResponse(
            "UP",
            "greenhouse-backend",
            Instant.now(),
            telemetryStore.isOnline(),
            lastTelemetryAt
        );
    }
}
```

El controller depende del puerto `TelemetryStore` (no de `InMemoryTelemetryStore`), igual que `GreenhouseService` en SPEC 03. `deviceOnline` sale de `isOnline()` y `lastTelemetryAt` de `getLatestSnapshot()`.

### `GreenhouseProperties` (modificado)

```java
package com.green.house.proyecto.green_house_backend_app.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "greenhouse")
public record GreenhouseProperties(Cors cors, Mqtt mqtt, Influx influx, Simulator simulator) {

    public record Cors(List<String> allowedOriginPatterns) {}

    public record Mqtt(
        boolean enabled,
        String brokerUrl,
        String clientId,
        String telemetryTopic,
        String commandsTopic,
        int qos,
        int staleThresholdSec
    ) {}

    public record Influx(
        boolean enabled,
        String url,
        String token,
        String org,
        String bucket
    ) {}

    public record Simulator(boolean enabled) {}
}
```

Al añadir el componente `simulator`, el record pasa de 3 a 4 componentes. Los constructores explícitos de los tests se actualizan a `new GreenhouseProperties(null, mqtt, null, null)` (`InMemoryTelemetryStoreTest`, `TelemetryMqttListenerTest`) y `new GreenhouseProperties(null, null, influx, null)` (`InfluxTelemetryHistoryAdapterTest`). `GreenhouseControllerTest` y `GreenHouseBackendAppApplicationTests` no se tocan: bindean por Spring y `application.yml` ya provee `simulator.enabled`.

### `application.yml` (modificado)

```yaml
spring:
  application:
    name: green_house_backend-app

greenhouse:
  cors:
    allowed-origin-patterns:
      - http://localhost:8081
      - http://localhost:8082
      - http://192.168.*.*:*
      - http://10.*.*.*:*
  mqtt:
    enabled: true
    broker-url: ${MQTT_BROKER_URL:tcp://localhost:1883}
    client-id: greenhouse-backend
    telemetry-topic: greenhouse/telemetry
    commands-topic: greenhouse/commands
    qos: 1
    stale-threshold-sec: 15
  influx:
    enabled: true
    url: ${INFLUXDB_URL:http://localhost:8086}
    token: ${DOCKER_INFLUXDB_INIT_ADMIN_TOKEN:dev-only-token-change-me}
    org: ${DOCKER_INFLUXDB_INIT_ORG:greenhouse}
    bucket: ${DOCKER_INFLUXDB_INIT_BUCKET:greenhouse-telemetry}
  simulator:
    enabled: false
```

`greenhouse.simulator.enabled` es `false` por defecto: en producción y en los tests nunca se levanta el simulador. Se activa solo en desarrollo con `--greenhouse.simulator.enabled=true` (o `SIMULATOR_ENABLED=true`/`GREENHOUSE_SIMULATOR_ENABLED=true` vía relaxed binding). El nombre usa _relaxed binding_ (`enabled` no requiere conversión).

### `SimulatorConfig` (nuevo)

```java
package com.green.house.proyecto.green_house_backend_app.infrastructure.simulator;

import com.green.house.proyecto.green_house_backend_app.config.GreenhouseProperties;
import org.eclipse.paho.client.mqttv3.MqttException;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
@ConditionalOnProperty(prefix = "greenhouse.simulator", name = "enabled", havingValue = "true")
@ConditionalOnProperty(prefix = "greenhouse.mqtt", name = "enabled", havingValue = "true")
public class SimulatorConfig {

    @Bean
    public Esp32MqttSimulator esp32MqttSimulator(GreenhouseProperties properties) throws MqttException {
        return new Esp32MqttSimulator(properties);
    }
}
```

Dos `@ConditionalOnProperty` sobre la misma clase se combinan con **AND**: `@EnableScheduling` (y por tanto el bean) solo existe si `greenhouse.simulator.enabled=true` **y** `greenhouse.mqtt.enabled=true`. Con el simulador apagado no hay tareas `@Scheduled` activas ni cliente MQTT del simulador. Si el simulador estuviera encendido pero MQTT apagado, no tendría sentido conectar al broker, de ahí la segunda condición.

### `Esp32MqttSimulator` (nuevo)

```java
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
```

Notas de diseño:

- **Ciclo de vida:** conexión y suscripción en el constructor (fail-fast si el broker no está, ver decisiones), `@Scheduled(fixedRate = 2000)` publica cada 2 s, `@PreDestroy shutdown()` desconecta y cierra.
- **Reglas físicas respetadas:** riego automático cuando `soilMoisturePct < targetMoisturePct - hysteresisPct` y `pumpCooldownRemainingSec == 0`, con `PUMP_MAX_RUN_SEC = 10` y `PUMP_COOLDOWN_SEC = 30`; `fanActive` solo en `DAY` conservando `fanPwm` en `[230..245]`; `gateOpen` coherente con `gateMode` (`AUTO` según `proximityDistanceCm < PROXIMITY_THRESHOLD_CM`).
- **Comandos:** deserializa `CommandDTO` (Jackson 3) y aplica las 5 variantes con clamp defensivo; payload inválido → `log.warn` y se descarta. `SET_GATE_MODE` con `value:null` se ignora (Jackson no ejecuta `@NotNull` al deserializar).
- **Serialización:** `tools.jackson.databind.json.JsonMapper` (igual que `MqttCommandPublisher` y `TelemetryMqttListener` en SPEC 02), no `com.fasterxml.jackson`.
- **Estado:** primitivos mutados desde el hilo de scheduling y el hilo callback de Paho. Carrera benigna aceptada (ver decisiones).
- **`clientId`:** `properties.mqtt().clientId() + "-esp32-sim"` → `greenhouse-backend-esp32-sim`, distinto del backend y de su `-publisher`, para que Mosquitto los trate como clientes independientes.

### `GreenhouseEndToEndIntegrationTest` (nuevo)

```java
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
```

Detalles relevantes:

- `@SpringBootTest` carga el contexto real (sin Docker): `mqtt.enabled=false` (no conecta al broker), `influx.enabled=false` (activa `NoOpTelemetryHistoryAdapter`), `simulator.enabled=false` (no crea `SimulatorConfig` ni `@Scheduled`).
- El paso 2 invoca `TelemetryMqttListener.onTelemetry(...)` directamente (método público del `@Component` real), ejercitando parseo Jackson 3 → `TelemetryStore.save` → `TelemetryHistoryPort.record`.
- El paso 3 valida CORS real: con `Origin: http://localhost:8081`, Spring MVC emite `Access-Control-Expose-Headers` incluyendo `X-Device-Online`.
- La `@TestConfiguration` anidada se detecta automáticamente en `@SpringBootTest` y registra un `@ServiceActivator` no-op sobre `MQTT_OUTBOUND_CHANNEL`. Sin él, el `DirectChannel` sin suscriptor devolvería `false` en `send()` y `MqttCommandPublisher` lanzaría `MqttPublishException` → 502 (ver decisiones).
- `@AutoConfigureMockMvc` usa el paquete `org.springframework.boot.webmvc.test.autoconfigure` (relocalización Boot 4 ya observada en `GreenhouseControllerTest` con `@WebMvcTest`).

### Checklist de conexión HTTP para el cliente (Expo Web)

El frontend **no** se modifica en esta spec; solo se deja documentado el contrato que ya puede consumir:

- Base URL: `http://localhost:8080`.
- `GET /api/v1/greenhouse/telemetry` cada 2 s: leer `TelemetryDTO` (17 campos) y la cabecera `X-Device-Online` (ahora legible desde el navegador gracias a `Access-Control-Expose-Headers`).
- `GET /api/v1/health`: diagnosticar `deviceOnline` y `lastTelemetryAt` (null = sin datos todavía).
- `POST /api/v1/greenhouse/commands` con `Content-Type: application/json` y la propiedad polimórfica `"type"` (`SET_FAN_PWM`, `SET_LIGHT_PWM`, `SET_GATE_MODE`, `WATER_PUMP`, `SET_THRESHOLDS`); esperar `200` con el comando normalizado.

## Plan de implementación

1. **CORS.** Añadir `.exposedHeaders("X-Device-Online")` a `CorsConfig.addCorsMappings`. _Verificación:_ `.\mvnw.cmd clean compile`.
2. **Health enriquecido.** Ampliar `HealthResponse` con `deviceOnline` y `lastTelemetryAt`, e inyectar `TelemetryStore` en `HealthController`. _Verificación:_ `.\mvnw.cmd clean compile`.
3. **Config del simulador (record + yml + tests).** Añadir `record Simulator(boolean enabled)` a `GreenhouseProperties` y `greenhouse.simulator.enabled: false` a `application.yml`. Actualizar en el mismo paso los tres tests (`InMemoryTelemetryStoreTest`, `TelemetryMqttListenerTest` → `new GreenhouseProperties(null, mqtt, null, null)`; `InfluxTelemetryHistoryAdapterTest` → `new GreenhouseProperties(null, null, influx, null)`). _Verificación:_ `.\mvnw.cmd clean compile` + `.\mvnw.cmd test`.
4. **`SimulatorConfig`.** Crear la `@Configuration` con `@EnableScheduling` y doble `@ConditionalOnProperty` (simulator + mqtt). _Verificación:_ `.\mvnw.cmd clean compile`.
5. **`Esp32MqttSimulator`.** Implementar el cliente Paho v3 (`@Scheduled`, callback de comandos, `@PreDestroy`). _Verificación:_ `.\mvnw.cmd clean compile`.
6. **Test E2E.** Crear `GreenhouseEndToEndIntegrationTest` con `@SpringBootTest` + `@AutoConfigureMockMvc` + `@TestPropertySource` y el consumidor no-op del canal outbound. _Verificación:_ `.\mvnw.cmd test "-Dtest=GreenhouseEndToEndIntegrationTest"`.
7. **Prueba manual E2E (documentada).** Ver subsección siguiente.

### Prueba manual de extremo a extremo (paso 7, con simulador)

```powershell
# 1. Infraestructura local (Mosquitto + InfluxDB)
docker compose up -d

# 2. Arrancar backend con el simulador activo
.\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=--greenhouse.simulator.enabled=true"

# 3. Health enriquecido (espera deviceOnline:true y lastTelemetryAt no nulo al cabo de ~2 s)
curl.exe -i http://localhost:8080/api/v1/health

# 4. Telemetría con cabecera CORS (simular origen Expo Web)
curl.exe -i -H "Origin: http://localhost:8081" http://localhost:8080/api/v1/greenhouse/telemetry

# 5. Comando con clamp (espera 200 con value:230)
curl.exe -i -X POST http://localhost:8080/api/v1/greenhouse/commands -H "Content-Type: application/json" -d '{"type":"SET_FAN_PWM","value":200}'

# 6. Verificar que el simulador recibió el comando y siguió publicando (logs del backend)
```

Verificación esperada: el paso 3 muestra `deviceOnline:true` y `lastTelemetryAt` poblado; el paso 4 muestra `X-Device-Online: true` y `Access-Control-Expose-Headers: X-Device-Online`; el paso 5 devuelve `{"type":"SET_FAN_PWM","value":230}`; en los logs del backend aparece `Simulador ESP32: comando aplicado -> SetFanPwm[value=230]`. El flujo completo `Simulador ESP32 → Mosquitto → Backend → InfluxDB + API REST → Frontend` queda cubierto sin hardware físico.

## Criterios de aceptación

- [ ] `.\mvnw.cmd clean compile` termina sin errores.
- [ ] `.\mvnw.cmd test` termina en verde con Mosquitto/Docker/InfluxDB apagado (`mqtt.enabled=false`, `influx.enabled=false`, `simulator.enabled=false`).
- [ ] `CorsConfig` incluye `.exposedHeaders("X-Device-Online")`.
- [ ] `HealthResponse` expone `status`, `service`, `timestamp`, `deviceOnline` (`boolean`) y `lastTelemetryAt` (`Instant`, anulable).
- [ ] `GET /api/v1/health` con store vacío devuelve `200` con `deviceOnline:false` y `lastTelemetryAt:null`; tras una lectura devuelve `deviceOnline:true` y `lastTelemetryAt` no nulo.
- [ ] `GreenhouseProperties` expone `greenhouse.simulator.enabled` con default `false` en `application.yml`; el record tiene 4 componentes y los tres tests unitarios usan la nueva aridad.
- [ ] `SimulatorConfig` está condicionada a `greenhouse.simulator.enabled=true` **y** `greenhouse.mqtt.enabled=true`, y habilita `@EnableScheduling`; con el simulador apagado no hay tareas `@Scheduled` activas.
- [ ] `Esp32MqttSimulator` publica cada 2 s un `TelemetryDTO` válido (17 campos) al tópico `telemetryTopic`, con `clientId = <client-id>-esp32-sim`, respetando riego automático + cooldown, ventilador según fotoperiodo y compuerta según `gateMode`.
- [ ] `Esp32MqttSimulator` está suscrito a `commandsTopic`, deserializa `CommandDTO` con Jackson 3 y aplica las 5 variantes; un payload inválido se descarta con `log.warn`.
- [ ] `Esp32MqttSimulator` desconecta y cierra el `MqttClient` en `@PreDestroy`.
- [ ] `GreenhouseEndToEndIntegrationTest` valida el flujo de 5 pasos (health vacío → listener → telemetría con CORS → health enriquecido → comando con clamp `200→230`).
- [ ] Documentación del checklist HTTP del cliente y de la prueba manual E2E con Docker + simulador presente en esta spec.

## Decisiones tomadas y descartadas

- **Sí:** `exposedHeaders("X-Device-Online")` en `CorsConfig` (el navegador solo expone al JS de Expo Web las cabeceras listadas en `Access-Control-Expose-Headers`). **No:** `exposedHeaders("*")` (más superficie de la necesaria).
- **Sí:** `HealthResponse` con `deviceOnline` + `lastTelemetryAt` derivados de `TelemetryStore`, con `lastTelemetryAt` anulable para distinguir "sin dato" de "dato stale". **No:** meter el `TelemetryDTO` completo en el health (no es el objetivo).
- **Sí:** `record Simulator(boolean enabled)` + default `false` en `application.yml` (misma fuente única de verdad que SPEC 02/04). **No:** `@DefaultValue` en el record.
- **Sí:** `@EnableScheduling` en `SimulatorConfig` condicionada (doble `@ConditionalOnProperty`). **No:** `@EnableScheduling` en la clase principal (activaría el scheduling siempre, incluso sin simulador).
- **Sí:** cliente Paho v3 directo (`MqttClient` + `MemoryPersistence`) para el simulador, con `automaticReconnect` gestionado por Paho. **No:** reutilizar `MqttPahoClientFactory`/adapters Spring Integration del backend (el simulador es un actor MQTT independiente con su propio `clientId`).
- **Sí:** `@PreDestroy shutdown()` (disconnect + close). **No:** `@Bean(destroyMethod = "close")` (llamaría solo `close()` y omitiría `disconnect()`).
- **Sí:** fail-fast en el constructor si el broker no está (`MqttException`); el flujo E2E levanta `docker compose up -d` antes de `spring-boot:run`. **No:** reintentos propios de conexión inicial (complejidad innecesaria en un dev-tool).
- **Sí:** Jackson 3 (`tools.jackson.databind.json.JsonMapper` + `tools.jackson.core.JacksonException`) para publicar telemetría y deserializar comandos, en paridad con SPEC 02/03. **No:** `com.fasterxml.jackson.databind.ObjectMapper`.
- **Sí:** consumidor no-op del canal outbound **solo en el test E2E** para que `POST /commands` devuelva `200` con `mqtt.enabled=false`. Con `autoStartup=false` el endpoint real no se suscribe y el `DirectChannel` sin suscriptor devuelve `false` en `send()` → `MqttPublishException` → `502`. **No:** mockear `GreenhouseService` ni `MqttCommandPublisher` (se perdería el flujo real entre capas), ni alterar el `MqttConfig` de producción.
- **Sí:** estado del simulador con primitivos sin sincronización (carrera benigna entre el hilo de scheduling y el callback de Paho). **No:** `synchronized`/`AtomicReference` (complejidad innecesaria en un simulador de desarrollo).
- **No:** tocar `TelemetryDTO`/`CommandDTO` (fijados en SPEC 01), ni el firmware del ESP32, ni el frontend.

## Riesgos

| Riesgo                                                                                                                  | Mitigación                                                                                                                                            |
| ----------------------------------------------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------- |
| `POST /commands` con `mqtt.enabled=false` devuelve `502` (el `DirectChannel` outbound sin suscriptor rechaza el `send`) | Consumidor no-op registrado en el `@TestConfiguration` del E2E; documentado en decisiones.                                                            |
| El `@Bean` del simulador falla al arrancar si el broker no está levantado                                               | Fail-fast documentado; el flujo E2E levanta `docker compose up -d` antes de `spring-boot:run`.                                                        |
| `@EnableScheduling` activa tareas aunque el simulador esté apagado                                                      | Doble `@ConditionalOnProperty` en `SimulatorConfig`; `test` en verde sin scheduling lo valida.                                                        |
| `GreenhouseProperties` pasa de 3 a 4 componentes y rompe constructores de tests                                         | Actualizar `InMemoryTelemetryStoreTest`, `TelemetryMqttListenerTest` e `InfluxTelemetryHistoryAdapterTest`; `clean compile` lo valida.                |
| `Instant lastTelemetryAt` nulo serializado como `null` (vs omitido)                                                     | Jackson serializa `null` por defecto (sin `NON_NULL`); el paso 1 del E2E lo valida con `jsonPath().value(nullValue())`.                               |
| Confundir Jackson 2 con Jackson 3 en el simulador                                                                       | `tools.jackson.databind.json.JsonMapper` + `tools.jackson.core.JacksonException` (igual que SPEC 02/03).                                              |
| El simulador recibe `SET_GATE_MODE` con `value:null` (Jackson no ejecuta `@NotNull` al deserializar)                    | Guard `value != null` en `applyCommand` con `log.warn`.                                                                                               |
| Cabecera `X-Device-Online` no legible en Expo Web sin `Access-Control-Expose-Headers`                                   | `.exposedHeaders("X-Device-Online")`; validado en el paso 3 del E2E.                                                                                  |
| El fotoperiodo del simulador no coincide exactamente con el del firmware real                                           | Modelo simple 06:00–19:00 (13 h DAY / 11 h NIGHT); solo afecta al realismo del dato, no a los contratos.                                              |
| `@AutoConfigureMockMvc` en Boot 4 vive en un paquete distinto al de Boot 3                                              | Se usa `org.springframework.boot.webmvc.test.autoconfigure` (misma relocalización ya vista en `GreenhouseControllerTest`); `clean compile` lo valida. |

## Qué **no** está en esta spec

- Modificación del código fuente del frontend React Native (`api.service.ts` / TanStack Query) → solo se documenta el checklist de conexión HTTP.
- Desarrollo del firmware C++ del ESP32 físico → fase posterior de hardware.
- Autenticación/ACL en Mosquitto (`allow_anonymous true` se mantiene para desarrollo).
- Tests unitarios dedicados del simulador (la cobertura queda en el test E2E y en la prueba manual).
- Simulación de caídas/reconexiones del broker (la reconexión automática ya la gestiona Paho v3).

Cada uno de esos puntos, si llega a implementarse, va en su propia spec.
