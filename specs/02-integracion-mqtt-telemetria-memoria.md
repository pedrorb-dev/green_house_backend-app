# SPEC 02 — Integración MQTT (Mosquitto) y almacén de telemetría en memoria

> **Estado:** Aprobado
> **Fecha:** 2026-11-22
> **Objetivo:** Conectar el backend al broker Mosquitto mediante Spring Integration MQTT (Paho), almacenar la última lectura de telemetría en un almacén hilo-seguro en memoria con marca de tiempo de recepción y estado online, y publicar comandos hacia el ESP32, con tests que pasan en verde sin Docker.

## Alcance

**Dentro:**

- Dependencia Maven `org.springframework.integration:spring-integration-mqtt` (sin versión; la hereda `spring-boot-starter-parent`).
- Bloque tipado `greenhouse.mqtt.*` en `GreenhouseProperties` + `application.yml` (`enabled`, `brokerUrl`, `clientId`, `telemetryTopic`, `commandsTopic`, `qos`, `staleThresholdSec`).
- Almacén hilo-seguro en memoria: `TelemetrySnapshot` (record) + ampliación del puerto `TelemetryStore` (`getLatestSnapshot()`, `isOnline()`) + `InMemoryTelemetryStore` con `AtomicReference`.
- Cliente MQTT con Spring Integration: `MqttConfig` (client factory, canales, adaptador inbound, handler outbound), `TelemetryMqttListener`, `MqttCommandPublisher` y `MqttPublishException`.
- Tests unitarios del store, del listener y del publisher, y ajuste del test de contexto para que `.\mvnw.cmd test` pase sin broker.
- Documentación de la prueba manual E2E contra `greenhouse-mosquitto`.

**Fuera de alcance:**

- Endpoints REST `GET /api/v1/greenhouse/telemetry` y `POST /api/v1/greenhouse/commands` → **SPEC 03**.
- Validación de rangos y _clamp_ de negocio sobre los comandos entrantes → **SPEC 03**.
- Implementación de `TelemetryHistoryPort` con InfluxDB → **SPEC 04**.

## Arquitectura y contratos

### Estructura de archivos

Paquete base real: `com.green.house.proyecto.green_house_backend_app`.

```text
src/main/java/com/green/house/proyecto/green_house_backend_app/
├── domain/
│   ├── model/
│   │   └── TelemetrySnapshot.java            # NUEVO — record(TelemetryDTO, Instant)
│   └── port/
│       └── TelemetryStore.java               # MODIFICADO — +getLatestSnapshot(), +isOnline()
├── config/
│   └── GreenhouseProperties.java             # MODIFICADO — +record Mqtt(...)
├── infrastructure/
│   ├── memory/
│   │   └── InMemoryTelemetryStore.java       # NUEVO — AtomicReference<TelemetrySnapshot>
│   └── mqtt/
│       ├── MqttConfig.java                   # NUEVO — client factory + canales + adapters
│       ├── TelemetryMqttListener.java        # NUEVO — @ServiceActivator inbound
│       ├── MqttCommandPublisher.java         # NUEVO — implementa CommandPublisher
│       └── MqttPublishException.java         # NUEVO — RuntimeException controlada
src/main/resources/application.yml            # MODIFICADO — +bloque greenhouse.mqtt.*
src/test/java/.../GreenHouseBackendAppApplicationTests.java  # MODIFICADO — @TestPropertySource
src/test/java/.../infrastructure/memory/InMemoryTelemetryStoreTest.java   # NUEVO
src/test/java/.../infrastructure/mqtt/TelemetryMqttListenerTest.java      # NUEVO
src/test/java/.../infrastructure/mqtt/MqttCommandPublisherTest.java       # NUEVO
pom.xml                                        # MODIFICADO — +spring-integration-mqtt
```

### `pom.xml` (dependencia a añadir)

```xml
<dependency>
    <groupId>org.springframework.integration</groupId>
    <artifactId>spring-integration-mqtt</artifactId>
</dependency>
```

Sin `<version>`: la gestiona el BOM de `spring-boot-starter-parent` (igual que `spring-integration-http`). **Corrección (2026-11-22):** en `spring-integration-mqtt:7.2.0` el cliente Paho v3 es `optional=true`, por lo que **no** llega transitivamente; se declara explícitamente `org.eclipse.paho:org.eclipse.paho.client.mqttv3:1.2.5` (misma versión que figura en el POM de `spring-integration-mqtt:7.2.0`). El BOM de Boot 4.2.0 no gestiona esa versión.

### Jackson 3 (pitfall crítico, verificado en SPEC 01)

Spring Boot 4 usa **Jackson 3** (`tools.jackson.*`), no Jackson 2. Los tests de SPEC 01 ya usan `tools.jackson.databind.json.JsonMapper`. Consecuencias para esta spec:

- El mapper que auto-configura Spring Boot 4 es `tools.jackson.databind.json.JsonMapper` (subtipo de `tools.jackson.databind.ObjectMapper`). Se inyecta `JsonMapper`.
- La excepción de parseo/serialización es `tools.jackson.core.JacksonException` (unchecked, `extends RuntimeException`). **No** existe `com.fasterxml.jackson.core.JsonProcessingException` en este classpath.
- Las anotaciones (`@JsonTypeInfo`, `@JsonTypeName`, …) siguen en `com.fasterxml.jackson.annotation` (el módulo `jackson-annotations` no cambió de paquete).

### `GreenhouseProperties` (modificado)

```java
package com.green.house.proyecto.green_house_backend_app.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "greenhouse")
public record GreenhouseProperties(Cors cors, Mqtt mqtt) {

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
}
```

Los valores por defecto no van con `@DefaultValue` sino en `application.yml` (una sola fuente de verdad, visible y sobreescribible por variable de entorno). Ver decisiones.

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
```

`broker-url` usa el placeholder `${MQTT_BROKER_URL:tcp://localhost:1883}` para permitir override por entorno. Los nombres de clave usan _relaxed binding_ (`broker-url` → `brokerUrl`, `telemetry-topic` → `telemetryTopic`, `stale-threshold-sec` → `staleThresholdSec`).

### `TelemetrySnapshot` (nuevo record en `domain.model`)

```java
package com.green.house.proyecto.green_house_backend_app.domain.model;

import java.time.Instant;

public record TelemetrySnapshot(TelemetryDTO telemetry, Instant receivedAt) {}
```

### `TelemetryStore` (puerto modificado)

```java
package com.green.house.proyecto.green_house_backend_app.domain.port;

import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryDTO;
import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetrySnapshot;

import java.util.Optional;

public interface TelemetryStore {
    Optional<TelemetryDTO> getLatest();
    Optional<TelemetrySnapshot> getLatestSnapshot();
    void save(TelemetryDTO telemetry);
    boolean isOnline();
}
```

Se conserva `getLatest()` (la usará `GET /telemetry` en SPEC 03) y se añaden `getLatestSnapshot()` (telemetría + marca de tiempo) e `isOnline()`. `CommandPublisher` y `TelemetryHistoryPort` no cambian.

### `MqttConfig` (nuevo)

```java
package com.green.house.proyecto.green_house_backend_app.infrastructure.mqtt;

import com.green.house.proyecto.green_house_backend_app.config.GreenhouseProperties;
import org.eclipse.paho.client.mqttv3.MqttConnectOptions;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.integration.annotation.ServiceActivator;
import org.springframework.integration.channel.DirectChannel;
import org.springframework.integration.mqtt.core.DefaultMqttPahoClientFactory;
import org.springframework.integration.mqtt.core.MqttPahoClientFactory;
import org.springframework.integration.mqtt.inbound.MqttPahoMessageDrivenChannelAdapter;
import org.springframework.integration.mqtt.outbound.MqttPahoMessageHandler;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;

import java.time.Clock;

@Configuration
public class MqttConfig {

    public static final String MQTT_INPUT_CHANNEL = "mqttInputChannel";
    public static final String MQTT_OUTBOUND_CHANNEL = "mqttOutboundChannel";

    /** Reloj inyectable para que isOnline() sea determinista y testeable con Clock.fixed(...). */
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    public MqttPahoClientFactory mqttClientFactory(GreenhouseProperties properties) {
        var options = new MqttConnectOptions();
        options.setServerURIs(new String[] { properties.mqtt().brokerUrl() });
        options.setCleanSession(true);       // MQTT v3.1.1
        options.setAutomaticReconnect(true); // reconexión automática gestionada por Paho

        var factory = new DefaultMqttPahoClientFactory();
        factory.setConnectionOptions(options);
        return factory;
    }

    @Bean
    public MessageChannel mqttInputChannel() {
        return new DirectChannel();
    }

    @Bean
    public MessageChannel mqttOutboundChannel() {
        return new DirectChannel();
    }

    @Bean
    public MqttPahoMessageDrivenChannelAdapter mqttInbound(
            MqttPahoClientFactory clientFactory, GreenhouseProperties properties) {
        var adapter = new MqttPahoMessageDrivenChannelAdapter(
                properties.mqtt().clientId(),
                clientFactory,
                properties.mqtt().telemetryTopic());
        adapter.setCompletionTimeout(5000);
        adapter.setQos(properties.mqtt().qos());
        adapter.setOutputChannel(mqttInputChannel());
        // DefaultPahoMessageConverter entrega el payload como String (payloadAsBytes=false por defecto).
        adapter.setAutoStartup(properties.mqtt().enabled()); // desactiva la conexión en tests sin broker
        return adapter;
    }

    @Bean
    @ServiceActivator(inputChannel = MQTT_OUTBOUND_CHANNEL,
            autoStartup = "${greenhouse.mqtt.enabled:true}")
    public MessageHandler mqttOutbound(
            MqttPahoClientFactory clientFactory, GreenhouseProperties properties) {
        var handler = new MqttPahoMessageHandler(
                properties.mqtt().clientId() + "-publisher", clientFactory);
        handler.setDefaultTopic(properties.mqtt().commandsTopic());
        handler.setDefaultQos(properties.mqtt().qos());
        handler.setAsync(false); // publicación síncrona: fallo de broker → excepción
        return handler;
    }
}
```

`automaticReconnect` y `cleanSession` viven en el `MqttConnectOptions` (Paho v3) que el `DefaultMqttPahoClientFactory` expone vía `setConnectionOptions(...)`.

El `autoStartup` del adaptador inbound se fija con `setAutoStartup(enabled)`. El del handler outbound se fija con `@ServiceActivator(autoStartup = "${greenhouse.mqtt.enabled:true}")`, que es el atributo que controla el `SmartLifecycle` del endpoint consumer: `MqttPahoMessageHandler` implementa `ManageableLifecycle` (`start()`/`stop()`/`isRunning()`) pero **no** expone `setAutoStartup(...)`. Así ambos lados respetan `greenhouse.mqtt.enabled`.

Sobre el payload inbound: `DefaultPahoMessageConverter` convierte los `byte[]` entrantes a `String` UTF-8 de fábrica (`payloadAsBytes=false`), según la documentación de Spring Integration 7.1.1. Por eso el listener consume `String` y no `byte[]`.

### `TelemetryMqttListener` (nuevo)

```java
package com.green.house.proyecto.green_house_backend_app.infrastructure.mqtt;

import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryDTO;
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

    public TelemetryMqttListener(JsonMapper jsonMapper, TelemetryStore telemetryStore) {
        this.jsonMapper = jsonMapper;
        this.telemetryStore = telemetryStore;
    }

    @ServiceActivator(inputChannel = MqttConfig.MQTT_INPUT_CHANNEL)
    public void onTelemetry(String payload) {
        try {
            TelemetryDTO telemetry = jsonMapper.readValue(payload, TelemetryDTO.class);
            telemetryStore.save(telemetry);
        } catch (JacksonException e) {
            // JSON truncado/inválido del ESP32: se registra y se descarta sin romper el adaptador.
            log.warn("Descartando telemetría con JSON inválido: {}", e.getMessage());
        }
    }
}
```

`readValue(String, TelemetryDTO.class)` lanza `JacksonException` (unchecked). El `catch` aísla el fallo para que un mensaje corrupto no interrumpa el `MqttPahoMessageDrivenChannelAdapter`.

Se eligió la variante `String` del listener en lugar de fijar `converter.setPayloadAsBytes(true)`: respeta el comportamiento por defecto del convertidor y evita configuración adicional. El test unitario pasa un `String` directamente, igual que lo haría el adaptador en runtime.

### `MqttPublishException` (nuevo)

```java
package com.green.house.proyecto.green_house_backend_app.infrastructure.mqtt;

public class MqttPublishException extends RuntimeException {

    public MqttPublishException(String message) {
        super(message);
    }

    public MqttPublishException(String message, Throwable cause) {
        super(message, cause);
    }
}
```

### `MqttCommandPublisher` (nuevo)

```java
package com.green.house.proyecto.green_house_backend_app.infrastructure.mqtt;

import com.green.house.proyecto.green_house_backend_app.domain.model.CommandDTO;
import com.green.house.proyecto.green_house_backend_app.domain.port.CommandPublisher;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.integration.support.MessageBuilder;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

@Component
public class MqttCommandPublisher implements CommandPublisher {

    private final JsonMapper jsonMapper;
    private final MessageChannel mqttOutboundChannel;

    public MqttCommandPublisher(
            JsonMapper jsonMapper,
            @Qualifier(MqttConfig.MQTT_OUTBOUND_CHANNEL) MessageChannel mqttOutboundChannel) {
        this.jsonMapper = jsonMapper;
        this.mqttOutboundChannel = mqttOutboundChannel;
    }

    @Override
    public void publish(CommandDTO command) {
        final byte[] payload;
        try {
            payload = jsonMapper.writeValueAsBytes(command);
        } catch (JacksonException e) {
            throw new MqttPublishException("No se pudo serializar el comando a JSON: " + command, e);
        }

        try {
            Message<byte[]> message = MessageBuilder.withPayload(payload).build();
            boolean sent = mqttOutboundChannel.send(message);
            if (!sent) {
                throw new MqttPublishException("El canal MQTT rechazó el mensaje del comando");
            }
        } catch (RuntimeException e) {
            throw new MqttPublishException("Error publicando comando en MQTT: " + command, e);
        }
    }
}
```

La serialización respeta la propiedad polimórfica `"type"` (ya garantizada por `@JsonTypeName` en SPEC 01). El handler outbound es síncrono (`setAsync(false)`), así que un broker caído lanza `MessagingException` (RuntimeException) que aquí se envuelve en `MqttPublishException`.

### `InMemoryTelemetryStore` (nuevo)

```java
package com.green.house.proyecto.green_house_backend_app.infrastructure.memory;

import com.green.house.proyecto.green_house_backend_app.config.GreenhouseProperties;
import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryDTO;
import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetrySnapshot;
import com.green.house.proyecto.green_house_backend_app.domain.port.TelemetryStore;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

@Component
public class InMemoryTelemetryStore implements TelemetryStore {

    private final AtomicReference<TelemetrySnapshot> latest = new AtomicReference<>();
    private final int staleThresholdSec;
    private final Clock clock;

    public InMemoryTelemetryStore(GreenhouseProperties properties, Clock clock) {
        this.staleThresholdSec = properties.mqtt().staleThresholdSec();
        this.clock = clock;
    }

    @Override
    public void save(TelemetryDTO telemetry) {
        latest.set(new TelemetrySnapshot(telemetry, clock.instant()));
    }

    @Override
    public Optional<TelemetryDTO> getLatest() {
        return getLatestSnapshot().map(TelemetrySnapshot::telemetry);
    }

    @Override
    public Optional<TelemetrySnapshot> getLatestSnapshot() {
        return Optional.ofNullable(latest.get());
    }

    @Override
    public boolean isOnline() {
        TelemetrySnapshot snapshot = latest.get();
        if (snapshot == null) {
            return false;
        }
        long ageSec = Duration.between(snapshot.receivedAt(), clock.instant()).getSeconds();
        return ageSec <= staleThresholdSec;
    }
}
```

`AtomicReference<TelemetrySnapshot>` garantiza lecturas/escrituras seguras y atómicas entre el hilo receptor MQTT y los futuros hilos HTTP de Tomcat, sin `synchronized` ni locks.

## Plan de implementación

1. **Dependencia MQTT.** Añadir `spring-integration-mqtt` a `pom.xml`. _Verificación:_ `.\mvnw.cmd clean compile`.
2. **Config tipada.** Añadir `record Mqtt(...)` a `GreenhouseProperties` y el bloque `greenhouse.mqtt.*` a `application.yml`. _Verificación:_ `.\mvnw.cmd clean compile`.
3. **Snapshot + puerto.** Crear `TelemetrySnapshot` y ampliar `TelemetryStore` (`getLatestSnapshot()`, `isOnline()`). _Verificación:_ `.\mvnw.cmd clean compile`.
4. **Almacén en memoria.** Implementar `InMemoryTelemetryStore` (`@Component`, `AtomicReference`). _Verificación:_ `.\mvnw.cmd clean compile`.
5. **Config MQTT.** Crear `MqttConfig` (bean `Clock`, `MqttPahoClientFactory`, canales, adaptador inbound con `setAutoStartup(enabled)`, handler outbound con `@ServiceActivator(autoStartup="${greenhouse.mqtt.enabled:true}")`). _Verificación:_ `.\mvnw.cmd clean compile`.
6. **Listener y publicador.** Crear `MqttPublishException`, `TelemetryMqttListener` y `MqttCommandPublisher`. _Verificación:_ `.\mvnw.cmd clean compile`.
7. **Tests.** Añadir `InMemoryTelemetryStoreTest`, `TelemetryMqttListenerTest`, `MqttCommandPublisherTest`, y `@TestPropertySource(properties = "greenhouse.mqtt.enabled=false")` sobre `GreenHouseBackendAppApplicationTests`. _Verificación:_ `.\mvnw.cmd test` (en verde sin Docker/Mosquitto).
8. **Prueba manual E2E (documentada).** Ver subsección siguiente.

### Prueba manual de extremo a extremo (paso 8)

```powershell
# 1. Broker local
docker compose up -d

# 2. Escuchar comandos (terminal 1)
docker exec -it greenhouse-mosquitto mosquitto_sub -h localhost -t greenhouse/commands -v

# 3. Arrancar backend (terminal 2)
.\mvnw.cmd spring-boot:run

# 4. Publicar telemetría de prueba (terminal 3)
docker exec -it greenhouse-mosquitto mosquitto_pub -h localhost -t greenhouse/telemetry -m '{"temperatureC":25.4,"humidityPct":60.0,"dhtOk":true,"soilMoisturePct":62.0,"soilRaw":1520,"photoperiodState":"DAY","secondsToPhotoperiodChange":46800,"proximityDistanceCm":25,"gateMode":"AUTO","gateOpen":false,"fanActive":true,"fanPwm":235,"lightPwm":128,"pumpActive":false,"pumpCooldownRemainingSec":0,"targetMoisturePct":65,"hysteresisPct":10}'
```

Verificación esperada: el log del backend no muestra warnings de JSON inválido y el almacén recibe la lectura; la publicación de un comando (posterior, en SPEC 03) aparecería en `greenhouse/commands`.

## Criterios de aceptación

- [ ] `.\mvnw.cmd clean compile` termina sin errores.
- [ ] `.\mvnw.cmd test` termina en verde con Mosquitto/Docker apagado.
- [ ] `GreenhouseProperties` expone `greenhouse.mqtt.*` con los 7 campos; `application.yml` fija los defaults (`enabled:true`, `broker-url:tcp://localhost:1883`, `client-id:greenhouse-backend`, `telemetry-topic:greenhouse/telemetry`, `commands-topic:greenhouse/commands`, `qos:1`, `stale-threshold-sec:15`) y `broker-url` es sobreescribible por `MQTT_BROKER_URL`.
- [ ] `TelemetryStore` declara `getLatest()`, `getLatestSnapshot()`, `save(TelemetryDTO)` e `isOnline()`.
- [ ] `InMemoryTelemetryStore` usa `AtomicReference<TelemetrySnapshot>`; estado inicial vacío y `isOnline()==false`.
- [ ] Test unitario: tras `save`, `getLatestSnapshot()` devuelve telemetría con `receivedAt` no nulo; `isOnline()` es `true` dentro de `staleThresholdSec` y `false` fuera.
- [ ] Test unitario: `TelemetryMqttListener` con un payload `String` de JSON válido actualiza el store; con JSON corrupto no lanza y el store queda intacto.
- [ ] Test unitario: `MqttCommandPublisher` emite JSON con `"type"` correcto para las 5 variantes de `CommandDTO`; un canal que rechaza/falla produce `MqttPublishException`.
- [ ] Con `greenhouse.mqtt.enabled=false`, el contexto Spring arranca sin intentar conectar al broker.
- [ ] Documentación del flujo manual E2E con `mosquitto_pub`/`mosquitto_sub` presente en esta spec.

## Decisiones tomadas y descartadas

- **Sí:** Jackson 3 (`tools.jackson`). Se inyecta `tools.jackson.databind.json.JsonMapper` y se captura `tools.jackson.core.JacksonException`. **No:** `com.fasterxml.jackson.databind.ObjectMapper` / `JsonProcessingException`, que son Jackson 2 y no existen en este classpath (verificado en los tests de SPEC 01).
- **Sí:** adaptador Paho **v3** (`MqttPahoMessageDrivenChannelAdapter` + `MqttConnectOptions`) con `cleanSession`/`automaticReconnect`. **No:** `Mqttv5PahoMessageDrivenChannelAdapter` (MQTT 5): el `listener 1883` de Mosquitto habla MQTT 3.1.1 y `cleanSession` es un concepto v3.
- **Sí:** defaults de configuración en `application.yml` (con placeholder `${MQTT_BROKER_URL:...}`), no `@DefaultValue` en el record. Una sola fuente de verdad, visible y sobreescribible por entorno.
- **Sí:** `TelemetrySnapshot(TelemetryDTO, Instant)` + ampliar `TelemetryStore`. **No:** dos `AtomicReference` separados (DTO + Instant): un solo `AtomicReference<TelemetrySnapshot>` mantiene atómica la pareja.
- **Sí:** reloj inyectable (`Clock`) en el store para que `isOnline()` sea determinista en tests (`Clock.fixed`). El bean `Clock` vive en `MqttConfig` por economía de archivos; puede moverse a `config` si se prefiere.
- **Sí:** `setAutoStartup(greenhouse.mqtt.enabled)` en el adaptador inbound y `@ServiceActivator(autoStartup = "${greenhouse.mqtt.enabled:true}")` en el handler outbound, para que ambos extremos respeten por igual el apagado en tests sin broker. **No:** `handler.setAutoStartup(...)`: `MqttPahoMessageHandler`/`AbstractMqttMessageHandler` implementan `ManageableLifecycle` pero no exponen ese setter; el flag de auto-arranque del consumer se controla desde la anotación.
- **Sí:** `@TestPropertySource(properties = "greenhouse.mqtt.enabled=false")` sobre el test de contexto. **No:** `src/test/resources/application.yml`, que _sombrea_ por completo el `application.yml` principal (no se fusionan) y obligaría a duplicar `cors` y `spring.application.name`.
- **Sí:** payload del listener como `String`: `DefaultPahoMessageConverter` entrega los mensajes entrantes como `String` UTF-8 de fábrica (`payloadAsBytes=false`). La deserialización la hace el propio listener con `JsonMapper` (evita acoplarse a un `MappingJackson2MessageConverter` de Jackson 2). **No:** declarar un `DefaultPahoMessageConverter` con `setPayloadAsBytes(true)` para mantener `onTelemetry(byte[])`: es configuración extra sin beneficio y contradice el default de la librería.
- **Sí:** `MqttPublishException` como `RuntimeException` en `infrastructure.mqtt` (SPEC 03 la mapeará en `GlobalExceptionHandler`). **No:** excepción checked: `CommandPublisher.publish` no declara `throws`, y Jackson 3 ya es unchecked.
- **Sí:** publicación outbound síncrona (`setAsync(false)`) para poder detectar y envolver fallos de broker en `MqttPublishException`.
- **No:** endpoints REST, validación/clamp de comandos ni InfluxDB (SPEC 03/04).

## Riesgos

| Riesgo                                                                                                                                                 | Mitigación                                                                                                                                                                                                                      |
| ------------------------------------------------------------------------------------------------------------------------------------------------------ | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Confundir Jackson 2 con Jackson 3 (excepción o mapper equivocados) en el listener/publicador                                                           | Se fija en esta spec: `tools.jackson.databind.json.JsonMapper` + `tools.jackson.core.JacksonException`; cubierto por los tests del listener/publicador.                                                                         |
| `DefaultPahoMessageConverter` entrega `String` y no `byte[]` por defecto (`payloadAsBytes=false`): una firma `onTelemetry(byte[])` fallaría en runtime | Firma del listener fijada como `onTelemetry(String)` y test unitario con payload `String`, alineados con la documentación de Spring Integration 7.1.1.                                                                          |
| El contexto Spring intenta conectar al broker durante `contextLoads` y el test queda flaky/lento                                                       | `setAutoStartup(enabled)` en el inbound + `@ServiceActivator(autoStartup="${greenhouse.mqtt.enabled:true}")` en el outbound + `@TestPropertySource(enabled=false)`; criterio de aceptación verifica `test` en verde sin Docker. |
| `MqttPahoMessageDrivenChannelAdapter` deprecado en favor del adaptador v5 en Spring Integration 7                                                      | Sigue presente y funcional (v3). Si emitiera warning de deprecación, se registra en el riesgo y se evalúa migrar a v5 en una spec futura sin tocar los contratos.                                                               |
| Publicación síncrona bloquea el hilo HTTP si el broker no responde                                                                                     | `setAsync(false)` es deliberado para propagar fallos; en SPEC 03 se añade timeout/`GlobalExceptionHandler`. Riesgo acotado al volumen de comandos (bajo).                                                                       |
| `staleThresholdSec` acoplado a la config MQTT dentro del store de memoria                                                                              | Aceptado: vive bajo el mismo prefijo `greenhouse`. Si incomoda, se puede extraer un bloque `greenhouse.telemetry.stale-threshold-sec` en otra spec.                                                                             |

## Qué **no** está en esta spec

- Endpoints `GET /api/v1/greenhouse/telemetry` y `POST /api/v1/greenhouse/commands` → **SPEC 03**.
- Validación de rangos y _clamp_ de negocio sobre los comandos entrantes → **SPEC 03**.
- Mapeo de `MqttPublishException` a un `ErrorResponse` en el `GlobalExceptionHandler` → **SPEC 03**.
- Implementación de `TelemetryHistoryPort` con InfluxDB 2.7 y endpoint de historia → **SPEC 04**.
- Autenticación/ACL en Mosquitto (`allow_anonymous true` se mantiene para desarrollo) → fuera del alcance del proyecto por ahora.
