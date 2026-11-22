# SPEC 04 — Persistencia histórica de telemetría con InfluxDB 2.7 y endpoint de historial

> **Estado:** Implementado
> **Fecha:** 2026-11-22
> **Objetivo:** Persistir cada lectura de telemetría MQTT en InfluxDB 2.7 de forma resiliente (un fallo de InfluxDB no interrumpe la telemetría en memoria) y exponer `GET /api/v1/greenhouse/telemetry/history` con agregación temporal por ventanas (`1h`, `6h`, `24h`, `7d`) listas para las gráficas del frontend.

## Alcance

**Dentro:**

- Dependencia Maven `com.influxdb:influxdb-client-java:7.2.0` (con versión explícita; no la gestiona el BOM de Boot).
- Bloque tipado `greenhouse.influx.*` en `GreenhouseProperties` + `application.yml` (`enabled`, `url`, `token`, `org`, `bucket`), todos sobreescribibles por variable de entorno.
- Modelo de dominio `HistoryRange` (enum de ventanas) y `TelemetryHistoryPoint` (record de punto agregado), y ampliación del puerto `TelemetryHistoryPort` (`queryHistory(HistoryRange)`).
- Adaptadores `infrastructure.influx`: `InfluxConfig` (bean `InfluxDBClient` condicional), `InfluxTelemetryHistoryAdapter` (escritura resiliente + consulta Flux), `NoOpTelemetryHistoryAdapter` (modo deshabilitado para tests sin Docker) y `HistoryQueryException`.
- Cableado en el flujo MQTT (`TelemetryMqttListener` invoca `record(...)`) y exposición REST (`GreenhouseService.getHistory`, `GET /telemetry/history`, `GlobalExceptionHandler` → 502).
- Tests unitarios del adaptador, actualización de `TelemetryMqttListenerTest`, `GreenhouseServiceTest`, `GreenhouseControllerTest` y el test de contexto (`greenhouse.influx.enabled=false`).
- Documentación de la prueba manual E2E contra InfluxDB.

**Fuera de alcance:**

- Gráficas históricas en el frontend React Native (Expo) → fase posterior de la capa cliente.
- Políticas de retención (retention policy) o tareas de downsampling internas de InfluxDB.
- Cambios en los contratos `TelemetryDTO`/`CommandDTO` (fijados en SPEC 01 y respetados en SPEC 02/03).

## Arquitectura y contratos

### Estructura de archivos

Paquete base real: `com.green.house.proyecto.green_house_backend_app`.

```text
src/main/java/com/green/house/proyecto/green_house_backend_app/
├── domain/
│   ├── model/
│   │   ├── HistoryRange.java                # NUEVO — enum de ventanas temporales
│   │   └── TelemetryHistoryPoint.java       # NUEVO — record de punto agregado
│   ├── port/
│   │   └── TelemetryHistoryPort.java        # MODIFICADO — +queryHistory(HistoryRange)
│   └── service/
│       └── GreenhouseService.java           # MODIFICADO — +getHistory(String)
├── config/
│   └── GreenhouseProperties.java            # MODIFICADO — +record Influx(...)
├── infrastructure/
│   └── influx/                              # NUEVO — paquete (reservado en SPEC 01)
│       ├── InfluxConfig.java                # NUEVO — bean InfluxDBClient condicional
│       ├── InfluxTelemetryHistoryAdapter.java  # NUEVO — implementa TelemetryHistoryPort
│       ├── NoOpTelemetryHistoryAdapter.java    # NUEVO — no-op para tests sin Docker
│       └── HistoryQueryException.java       # NUEVO — RuntimeException
├── api/
│   └── rest/
│       ├── GreenhouseController.java        # MODIFICADO — +GET /telemetry/history
│       └── GlobalExceptionHandler.java      # MODIFICADO — +HistoryQueryException → 502
src/main/resources/application.yml           # MODIFICADO — +bloque greenhouse.influx.*
src/test/java/.../GreenHouseBackendAppApplicationTests.java         # MODIFICADO — +greenhouse.influx.enabled=false
src/test/java/.../infrastructure/influx/InfluxTelemetryHistoryAdapterTest.java # NUEVO
src/test/java/.../infrastructure/mqtt/TelemetryMqttListenerTest.java  # MODIFICADO — +assert record()
src/test/java/.../infrastructure/memory/InMemoryTelemetryStoreTest.java # MODIFICADO — constructor de GreenhouseProperties
src/test/java/.../domain/service/GreenhouseServiceTest.java          # MODIFICADO — +getHistory, fake del puerto
src/test/java/.../api/rest/GreenhouseControllerTest.java             # MODIFICADO — +GET /telemetry/history
pom.xml                                      # MODIFICADO — +influxdb-client-java
```

### `pom.xml` (dependencia a añadir)

```xml
<dependency>
    <groupId>com.influxdb</groupId>
    <artifactId>influxdb-client-java</artifactId>
    <version>7.2.0</version>
</dependency>
```

Con `<version>` explícita: el BOM de `spring-boot-starter-parent` 4.2.0 **no** gestiona `influxdb-client-java` (no forma parte del catálogo de dependencias gestionadas de Boot).

### `GreenhouseProperties` (modificado)

```java
package com.green.house.proyecto.green_house_backend_app.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "greenhouse")
public record GreenhouseProperties(Cors cors, Mqtt mqtt, Influx influx) {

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
}
```

Al añadir el componente `influx`, el record pasa de 2 a 3 componentes. Los constructores explícitos de los tests `TelemetryMqttListenerTest` e `InMemoryTelemetryStoreTest` (`new GreenhouseProperties(null, mqtt)`) se actualizan a `new GreenhouseProperties(null, mqtt, null)`.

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
```

Los placeholders `${DOCKER_INFLUXDB_INIT_*}` reutilizan exactamente las variables del `.env.example` de SPEC 01, de modo que `docker compose up -d` y el backend comparten la misma credencial/organización/bucket. Los nombres usan _relaxed binding_ (`broker-url` → `brokerUrl`, etc.).

### `HistoryRange` (nuevo enum en `domain.model`)

```java
package com.green.house.proyecto.green_house_backend_app.domain.model;

import java.util.Optional;

public enum HistoryRange {
    ONE_HOUR("1h", "-1h", "1m"),
    SIX_HOURS("6h", "-6h", "5m"),
    TWENTY_FOUR_HOURS("24h", "-24h", "15m"),
    SEVEN_DAYS("7d", "-7d", "1h");

    private final String label;
    private final String start;
    private final String window;

    HistoryRange(String label, String start, String window) {
        this.label = label;
        this.start = start;
        this.window = window;
    }

    public String label() { return label; }
    public String start() { return start; }
    public String window() { return window; }

    public static Optional<HistoryRange> fromLabel(String label) {
        for (HistoryRange range : values()) {
            if (range.label.equals(label)) {
                return Optional.of(range);
            }
        }
        return Optional.empty();
    }
}
```

Cada constante guarda tres datos de la ventana: `label` (el valor que llega por query param), `start` (el `range(start: ...)` de Flux) y `window` (el `aggregateWindow(every: ...)`).

### `TelemetryHistoryPoint` (nuevo record en `domain.model`)

```java
package com.green.house.proyecto.green_house_backend_app.domain.model;

import java.time.Instant;

public record TelemetryHistoryPoint(
    Instant timestamp,
    Double temperatureC,
    Double humidityPct,
    Double soilMoisturePct,
    Integer lightPwm,
    Integer fanPwm
) {}
```

Los campos numéricos son **envoltorios anulables** a propósito: una ventana temporal puede no contener lecturas de un sensor concreto (por `aggregateWindow(fn: mean, createEmpty: false)` o por series con huecos). El frontend interpreta `null` como "sin dato" en ese tramo.

### `TelemetryHistoryPort` (puerto modificado)

```java
package com.green.house.proyecto.green_house_backend_app.domain.port;

import com.green.house.proyecto.green_house_backend_app.domain.model.HistoryRange;
import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryDTO;
import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryHistoryPoint;

import java.util.List;

public interface TelemetryHistoryPort {
    void record(TelemetryDTO telemetry);
    List<TelemetryHistoryPoint> queryHistory(HistoryRange range);
}
```

Se conserva `record(TelemetryDTO)` (ya invocado por nadie todavía) y se añade `queryHistory(HistoryRange)`.

### `InfluxConfig` (nuevo)

```java
package com.green.house.proyecto.green_house_backend_app.infrastructure.influx;

import com.green.house.proyecto.green_house_backend_app.config.GreenhouseProperties;
import com.influxdb.client.InfluxDBClient;
import com.influxdb.client.InfluxDBClientFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class InfluxConfig {

    @Bean(destroyMethod = "close")
    @ConditionalOnProperty(prefix = "greenhouse.influx", name = "enabled",
            havingValue = "true", matchIfMissing = true)
    public InfluxDBClient influxDBClient(GreenhouseProperties properties) {
        GreenhouseProperties.Influx influx = properties.influx();
        return InfluxDBClientFactory.create(
            influx.url(),
            influx.token().toCharArray(),
            influx.org(),
            influx.bucket());
    }
}
```

El bean solo se crea cuando `greenhouse.influx.enabled=true` (o ausente). El cierre limpio se delega a Spring vía `destroyMethod = "close"` (ver decisiones). Cuando `enabled=false`, este bean no existe y es `NoOpTelemetryHistoryAdapter` el que implementa el puerto.

### `HistoryQueryException` (nueva, en `infrastructure.influx`)

```java
package com.green.house.proyecto.green_house_backend_app.infrastructure.influx;

public class HistoryQueryException extends RuntimeException {

    public HistoryQueryException(String message, Throwable cause) {
        super(message, cause);
    }
}
```

Igual que `MqttPublishException` (SPEC 02): `RuntimeException`, vive junto al adaptador que la lanza y la mapeará `GlobalExceptionHandler`.

### `NoOpTelemetryHistoryAdapter` (nuevo)

```java
package com.green.house.proyecto.green_house_backend_app.infrastructure.influx;

import com.green.house.proyecto.green_house_backend_app.domain.model.HistoryRange;
import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryDTO;
import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryHistoryPoint;
import com.green.house.proyecto.green_house_backend_app.domain.port.TelemetryHistoryPort;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@ConditionalOnProperty(prefix = "greenhouse.influx", name = "enabled", havingValue = "false")
public class NoOpTelemetryHistoryAdapter implements TelemetryHistoryPort {

    @Override
    public void record(TelemetryDTO telemetry) {
        // sin operación: InfluxDB deshabilitado
    }

    @Override
    public List<TelemetryHistoryPoint> queryHistory(HistoryRange range) {
        return List.of();
    }
}
```

Garantiza que siempre exista **exactamente una** implementación de `TelemetryHistoryPort`: el contexto Spring arranca y `.\mvnw.cmd test` pasa en verde sin levantar Docker.

### `InfluxTelemetryHistoryAdapter` (nuevo)

```java
package com.green.house.proyecto.green_house_backend_app.infrastructure.influx;

import com.green.house.proyecto.green_house_backend_app.config.GreenhouseProperties;
import com.green.house.proyecto.green_house_backend_app.domain.model.HistoryRange;
import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryDTO;
import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryHistoryPoint;
import com.green.house.proyecto.green_house_backend_app.domain.port.TelemetryHistoryPort;
import com.influxdb.client.InfluxDBClient;
import com.influxdb.client.domain.WritePrecision;
import com.influxdb.client.write.Point;
import com.influxdb.query.FluxRecord;
import com.influxdb.query.FluxTable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.Comparator;
import java.util.List;

@Component
@ConditionalOnProperty(prefix = "greenhouse.influx", name = "enabled",
        havingValue = "true", matchIfMissing = true)
public class InfluxTelemetryHistoryAdapter implements TelemetryHistoryPort {

    private static final Logger log = LoggerFactory.getLogger(InfluxTelemetryHistoryAdapter.class);
    private static final String MEASUREMENT = "greenhouse_telemetry";

    private final InfluxDBClient client;
    private final String bucket;
    private final Clock clock;

    public InfluxTelemetryHistoryAdapter(
            InfluxDBClient client, GreenhouseProperties properties, Clock clock) {
        this.client = client;
        this.bucket = properties.influx().bucket();
        this.clock = clock;
    }

    @Override
    public void record(TelemetryDTO telemetry) {
        Point point = Point.measurement(MEASUREMENT)
            .addTag("photoperiodState", telemetry.photoperiodState().name())
            .addTag("gateMode", telemetry.gateMode().name())
            .addField("temperatureC", telemetry.temperatureC())
            .addField("humidityPct", telemetry.humidityPct())
            .addField("dhtOk", telemetry.dhtOk())
            .addField("soilMoisturePct", telemetry.soilMoisturePct())
            .addField("soilRaw", telemetry.soilRaw())
            .addField("secondsToPhotoperiodChange", telemetry.secondsToPhotoperiodChange())
            .addField("proximityDistanceCm", telemetry.proximityDistanceCm())
            .addField("gateOpen", telemetry.gateOpen())
            .addField("fanActive", telemetry.fanActive())
            .addField("fanPwm", telemetry.fanPwm())
            .addField("lightPwm", telemetry.lightPwm())
            .addField("pumpActive", telemetry.pumpActive())
            .addField("pumpCooldownRemainingSec", telemetry.pumpCooldownRemainingSec())
            .addField("targetMoisturePct", telemetry.targetMoisturePct())
            .addField("hysteresisPct", telemetry.hysteresisPct())
            .time(clock.instant(), WritePrecision.MS);

        try {
            client.getWriteApiBlocking().writePoint(point);
        } catch (RuntimeException e) {
            // InfluxException extiende RuntimeException. Un fallo de escritura
            // (InfluxDB caído o lento) no debe interrumpir la telemetría en memoria.
            log.warn("No se pudo escribir la telemetría en InfluxDB: {}", e.getMessage());
        }
    }

    @Override
    public List<TelemetryHistoryPoint> queryHistory(HistoryRange range) {
        String flux = """
            from(bucket: "%s")
              |> range(start: %s)
              |> filter(fn: (r) => r._measurement == "greenhouse_telemetry")
              |> filter(fn: (r) => r._field == "temperatureC" or r._field == "humidityPct" or r._field == "soilMoisturePct" or r._field == "lightPwm" or r._field == "fanPwm")
              |> aggregateWindow(every: %s, fn: mean, createEmpty: false)
              |> group()
              |> pivot(rowKey: ["_time"], columnKey: ["_field"], valueColumn: "_value")
            """.formatted(bucket, range.start(), range.window());

        try {
            List<FluxTable> tables = client.getQueryApi().query(flux);
            return tables.stream()
                .flatMap(table -> table.getRecords().stream())
                .map(InfluxTelemetryHistoryAdapter::toHistoryPoint)
                .sorted(Comparator.comparing(TelemetryHistoryPoint::timestamp))
                .toList();
        } catch (RuntimeException e) {
            throw new HistoryQueryException(
                "Error consultando el historial en InfluxDB: " + e.getMessage(), e);
        }
    }

    private static TelemetryHistoryPoint toHistoryPoint(FluxRecord record) {
        return new TelemetryHistoryPoint(
            record.getTime(),
            toDouble(record.getValueByKey("temperatureC")),
            toDouble(record.getValueByKey("humidityPct")),
            toDouble(record.getValueByKey("soilMoisturePct")),
            toInt(record.getValueByKey("lightPwm")),
            toInt(record.getValueByKey("fanPwm"))
        );
    }

    private static Double toDouble(Object value) {
        return value == null ? null : ((Number) value).doubleValue();
    }

    private static Integer toInt(Object value) {
        return value == null ? null : ((Number) value).intValue();
    }
}
```

Notas de mapeo:

- **Escritura:** `photoperiodState` y `gateMode` son _tags_ (texto, `.name()`); los 15 campos restantes del `TelemetryDTO` son _fields_ numéricos/booleanos. El `Point` se escribe con `WriteApiBlocking` (síncrono) envuelto en `try-catch` para que un fallo del motor no se propague al hilo MQTT.
- **Consulta:** se filtra explícitamente por los 5 campos numéricos de `TelemetryHistoryPoint` **antes** de `aggregateWindow`, porque `record()` escribe también fields booleanos (`dhtOk`, `gateOpen`, `fanActive`, `pumpActive`) en el mismo measurement y `mean()` sobre series booleanas falla en runtime (`unsupported input type for mean: boolean`). El filtro además reduce el volumen leído por InfluxDB. Tras `pivot`, cada `FluxRecord` tiene `getTime()` (columna `_time`) y una columna por campo. Los helpers `toDouble`/`toInt` son null-safe y convierten `Number` (Flux devuelve `Long` para los campos enteros y `Double` para los decimales). El resultado se ordena por `timestamp`.
- El bean `Clock` se reutiliza del definido en `MqttConfig` (SPEC 02), que sigue registrado incluso con `greenhouse.mqtt.enabled=false`.

### `GreenhouseService` (modificado)

Se añade el puerto `TelemetryHistoryPort` al constructor y el método `getHistory(String)`.

```java
@Service
public class GreenhouseService {

    private final TelemetryStore telemetryStore;
    private final CommandPublisher commandPublisher;
    private final TelemetryHistoryPort telemetryHistoryPort;

    public GreenhouseService(TelemetryStore telemetryStore,
                             CommandPublisher commandPublisher,
                             TelemetryHistoryPort telemetryHistoryPort) {
        this.telemetryStore = telemetryStore;
        this.commandPublisher = commandPublisher;
        this.telemetryHistoryPort = telemetryHistoryPort;
    }

    // ... getTelemetry(), isDeviceOnline(), applyCommand() sin cambios ...

    public List<TelemetryHistoryPoint> getHistory(String rawRange) {
        HistoryRange range = HistoryRange.fromLabel(rawRange)
            .orElseThrow(() -> new InvalidCommandException(
                "range inválido: " + rawRange + " (valores válidos: 1h, 6h, 24h, 7d)"));
        return telemetryHistoryPort.queryHistory(range);
    }
}
```

El parseo devuelve `Optional` y el servicio traduce a `InvalidCommandException` (mapeada a `400`), de modo que el enum de `domain.model` no dependa de excepciones de `domain.service`.

### `GreenhouseController` (modificado)

```java
@GetMapping("/telemetry/history")
public List<TelemetryHistoryPoint> getHistory(
        @RequestParam(name = "range", defaultValue = "1h") String range) {
    return greenhouseService.getHistory(range);
}
```

`GET /api/v1/greenhouse/telemetry/history?range=1h` → `200 OK` con `List<TelemetryHistoryPoint>`. Sin `range` se usa `"1h"`. El controlador solo delega; el parseo y el error 400 viven en el servicio.

### `GlobalExceptionHandler` (modificado)

Se conservan los seis manejadores existentes y se añade uno:

```java
@ExceptionHandler(HistoryQueryException.class)
ResponseEntity<ErrorResponse> handleHistoryQuery(HistoryQueryException ex) {
    return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
        .body(new ErrorResponse("INFLUX_QUERY_ERROR", ex.getMessage(), Instant.now()));
}
```

Con el `import` de `HistoryQueryException` desde `infrastructure.influx`.

### Tests (enfoque)

**`InfluxTelemetryHistoryAdapterTest` (unitario, con Mockito, sin Spring):** construye el adaptador con un `InfluxDBClient`, `WriteApiBlocking` y `QueryApi` mockeados, un `GreenhouseProperties` falso y `Clock.fixed(...)`. Cubre:

- **Mapeo de `Point`:** captura el `Point` pasado a `writePoint(...)` y verifica sobre `point.toLineProtocol()` que contiene `measurement=greenhouse_telemetry`, las tags `photoperiodState=DAY` y `gateMode=AUTO`, y los fields clave (`temperatureC`, `fanPwm`, `lightPwm`, …).
- **Resiliencia:** `writePoint(...)` lanza `RuntimeException` → `record(...)` no propaga excepción (`assertDoesNotThrow`).
- **Parseo de filas Flux:** `query(...)` devuelve `List<FluxTable>` con registros que exponen `_time` y los 5 campos → `queryHistory(...)` devuelve la lista mapeada y ordenada cronológicamente; campos ausentes → `null` en el `TelemetryHistoryPoint`.

**`TelemetryMqttListenerTest` (modificado):** el constructor del listener pasa a `(JsonMapper, TelemetryStore, TelemetryHistoryPort)`. Se añade un fake de `TelemetryHistoryPort` y se verifica que un JSON válido invoca **tanto** `TelemetryStore.save` como `TelemetryHistoryPort.record`; con JSON corrupto no invoca ninguno de los dos.

**`GreenhouseServiceTest` (modificado):** el constructor del servicio pasa a 3 argumentos, así que se añade un `FakeTelemetryHistoryPort` (captura el `HistoryRange` recibido y devuelve una lista fija). Cubre: `getHistory("1h"|"6h"|"24h"|"7d")` delega con el enum correcto; `getHistory("99d")` lanza `InvalidCommandException`.

**`GreenhouseControllerTest` (modificado):** `@WebMvcTest(GreenhouseController.class)` + `@MockitoBean GreenhouseService`. Cubre:

- `GET /api/v1/greenhouse/telemetry/history` → `200` con lista JSON de `TelemetryHistoryPoint`.
- `GET .../history?range=99d` con servicio que lanza `InvalidCommandException` → `400` `INVALID_COMMAND`.
- `GET .../history?range=1h` con servicio que lanza `HistoryQueryException` → `502` `INFLUX_QUERY_ERROR`.

**`GreenHouseBackendAppApplicationTests` (modificado):**

```java
@TestPropertySource(properties = {
    "greenhouse.mqtt.enabled=false",
    "greenhouse.influx.enabled=false"
})
```

Para que `.\mvnw.cmd test` pase en verde sin Docker (activa `NoOpTelemetryHistoryAdapter` y no intenta crear el `InfluxDBClient`).

## Plan de implementación

1. **Dependencia InfluxDB.** Añadir `com.influxdb:influxdb-client-java:7.2.0` a `pom.xml`. _Verificación:_ `.\mvnw.cmd clean compile`.
2. **Config tipada.** Añadir `record Influx(...)` a `GreenhouseProperties` y el bloque `greenhouse.influx.*` a `application.yml`. Actualizar los dos tests que construyen `GreenhouseProperties` (`new GreenhouseProperties(null, mqtt, null)`). _Verificación:_ `.\mvnw.cmd clean compile`.
3. **Modelo y puerto.** Crear `HistoryRange` y `TelemetryHistoryPoint`; ampliar `TelemetryHistoryPort` con `queryHistory(HistoryRange)`. _Verificación:_ `.\mvnw.cmd clean compile`.
4. **Adaptador deshabilitado y excepción.** Crear `HistoryQueryException` y `NoOpTelemetryHistoryAdapter` (para que el contexto siga arrancando sin cliente). _Verificación:_ `.\mvnw.cmd clean compile`.
5. **Config y adaptador Influx.** Crear `InfluxConfig` (bean condicional con `destroyMethod="close"`) e `InfluxTelemetryHistoryAdapter` (`record` resiliente + `queryHistory` con Flux/pivot). _Verificación:_ `.\mvnw.cmd clean compile`.
6. **Cableado MQTT.** Inyectar `TelemetryHistoryPort` en `TelemetryMqttListener` e invocar `record(telemetry)` justo después de `telemetryStore.save(telemetry)`. _Verificación:_ `.\mvnw.cmd clean compile`.
7. **Capa de servicio y REST.** Añadir `getHistory(String)` a `GreenhouseService`, `GET /telemetry/history` a `GreenhouseController` y el manejador `HistoryQueryException → 502` en `GlobalExceptionHandler`. _Verificación:_ `.\mvnw.cmd clean compile`.
8. **Tests.** Crear `InfluxTelemetryHistoryAdapterTest`; actualizar `TelemetryMqttListenerTest`, `GreenhouseServiceTest`, `GreenhouseControllerTest` y `GreenHouseBackendAppApplicationTests` (`greenhouse.influx.enabled=false`). _Verificación:_ `.\mvnw.cmd test` (en verde sin Docker/InfluxDB).
9. **Prueba manual E2E (documentada).** Ver subsección siguiente.

### Prueba manual de extremo a extremo (paso 9)

```powershell
# 1. Infraestructura local (Mosquitto + InfluxDB)
docker compose up -d

# 2. Arrancar backend (MQTT + InfluxDB habilitados)
.\mvnw.cmd spring-boot:run

# 3. Publicar telemetría de prueba
docker exec -it greenhouse-mosquitto mosquitto_pub -h localhost -t greenhouse/telemetry -m '{"temperatureC":25.4,"humidityPct":60.0,"dhtOk":true,"soilMoisturePct":62.0,"soilRaw":1520,"photoperiodState":"DAY","secondsToPhotoperiodChange":46800,"proximityDistanceCm":25,"gateMode":"AUTO","gateOpen":false,"fanActive":true,"fanPwm":235,"lightPwm":128,"pumpActive":false,"pumpCooldownRemainingSec":0,"targetMoisturePct":65,"hysteresisPct":10}'

# 4. Verificar escritura directa en InfluxDB (consulta Flux con el token de .env)
docker exec -it greenhouse-influxdb influx query 'from(bucket: "greenhouse-telemetry") |> range(start: -1h) |> filter(fn: (r) => r._measurement == "greenhouse_telemetry")' --org greenhouse --token dev-only-token-change-me

# 5. Verificar el endpoint de historial (espera 200 con una lista no vacía)
curl.exe -i "http://localhost:8080/api/v1/greenhouse/telemetry/history?range=1h"
```

Verificación esperada: el paso 4 devuelve al menos una fila con la measurement `greenhouse_telemetry` y los fields; el paso 5 devuelve `200` con `[{"timestamp":...,"temperatureC":...,...}]`. Un `range=99d` devuelve `400 INVALID_COMMAND`.

## Criterios de aceptación

- [x] `.\mvnw.cmd clean compile` termina sin errores.
- [x] `.\mvnw.cmd test` termina en verde con Docker/InfluxDB apagado (`greenhouse.influx.enabled=false`).
- [x] `pom.xml` declara `com.influxdb:influxdb-client-java:7.2.0`.
- [x] `GreenhouseProperties` expone `greenhouse.influx.*` con 5 campos; `application.yml` fija los defaults (`enabled:true`, `url`, `token`, `org:greenhouse`, `bucket:greenhouse-telemetry`) y todos son sobreescribibles por variable de entorno.
- [x] `HistoryRange` tiene las 4 ventanas `ONE_HOUR("1h","-1h","1m")`, `SIX_HOURS("6h","-6h","5m")`, `TWENTY_FOUR_HOURS("24h","-24h","15m")`, `SEVEN_DAYS("7d","-7d","1h")`.
- [x] `TelemetryHistoryPoint` tiene `timestamp`, `temperatureC`, `humidityPct`, `soilMoisturePct` (Double), `lightPwm`, `fanPwm` (Integer).
- [x] `TelemetryHistoryPort` declara `record(TelemetryDTO)` y `queryHistory(HistoryRange)`.
- [x] `InfluxTelemetryHistoryAdapter.record` construye un `Point` con measurement `greenhouse_telemetry`, tags `photoperiodState`/`gateMode` y los 15 fields numéricos/booleanos, con timestamp `clock.instant()` en `WritePrecision.MS`.
- [x] `InfluxTelemetryHistoryAdapter.record` **no** lanza excepción cuando `writePoint` falla (registra `log.warn`); la telemetría en memoria no se ve afectada.
- [x] `InfluxTelemetryHistoryAdapter.queryHistory` ejecuta la consulta Flux (filtro por measurement **y por los 5 campos numéricos antes de `aggregateWindow`**, `range`, `aggregateWindow`, `group`, `pivot`) y devuelve `List<TelemetryHistoryPoint>` ordenada por `timestamp`; un fallo del motor lanza `HistoryQueryException`.
- [x] Con `greenhouse.influx.enabled=false`, `NoOpTelemetryHistoryAdapter` está activo (`record` no-op, `queryHistory` devuelve `List.of()`) y el contexto arranca.
- [x] `TelemetryMqttListener` invoca `TelemetryHistoryPort.record(telemetry)` tras `TelemetryStore.save(telemetry)`.
- [x] `GreenhouseService.getHistory("1h"|"6h"|"24h"|"7d")` delega con el `HistoryRange` correcto; `getHistory("99d")` lanza `InvalidCommandException`.
- [x] `GET /api/v1/greenhouse/telemetry/history` responde `200` con `List<TelemetryHistoryPoint>`; `range=99d` responde `400`; un fallo de InfluxDB responde `502` `INFLUX_QUERY_ERROR` (formato `ErrorResponse` uniforme).
- [x] Documentación del flujo manual E2E con `mosquitto_pub`, `influx query` y `curl.exe .../history?range=1h` presente en esta spec.

## Decisiones tomadas y descartadas

- **Sí:** `influxdb-client-java:7.2.0` con versión explícita. **No:** sin `<version>` (el BOM de Boot 4.2.0 no la gestiona).
- **Sí:** defaults en `application.yml` con placeholders `${...}` reutilizando las variables `DOCKER_INFLUXDB_INIT_*` de `.env.example`. **No:** `@DefaultValue` en el record (misma fuente única de verdad que SPEC 02).
- **Sí:** activar/desactivar el cliente con `@ConditionalOnProperty` (`matchIfMissing = true`) + `NoOpTelemetryHistoryAdapter` con `havingValue = "false"`. Garantiza exactamente una implementación del puerto y `test` en verde sin Docker. **No:** un único adaptador que haga `if (enabled)` interno.
- **Sí:** cerrar `InfluxDBClient` con `@Bean(destroyMethod = "close")`. **No:** `@PreDestroy` manual en `InfluxConfig` (tendría que guardar la referencia del bean y comprobar `null` cuando `enabled=false`; `destroyMethod` es el mecanismo idiomático de Spring y `InfluxDBClient` expone `close()`).
- **Sí:** `WriteApiBlocking` (síncrono) con `try-catch(RuntimeException)` + `log.warn`. **No:** `WriteApi` asíncrono: el fallo ocurre en el callback/cola y no se capturaría en el `try-catch`, complicando el test de resiliencia. `InfluxException` **extiende** `RuntimeException`, así que un solo `catch (RuntimeException)` basta (un multi-catch `RuntimeException | InfluxException` no compila).
- **Sí:** filtrar por `_field` explícitamente (`temperatureC`, `humidityPct`, `soilMoisturePct`, `lightPwm`, `fanPwm`) **antes** de `aggregateWindow`. **No:** aplicar `mean()` sobre el measurement completo: `record()` guarda fields booleanos (`dhtOk`, `gateOpen`, `fanActive`, `pumpActive`) y Flux lanza `unsupported input type for mean: boolean` en runtime con InfluxDB real. Los tests con mocks no cubren el motor Flux, por eso el filtro queda fijado aquí (reduce además los datos leídos).
- **Sí:** añadir `|> group()` antes de `pivot` en la consulta Flux. **No:** omitirlo: las tags `photoperiodState`/`gateMode` forman parte del _group key_ y variarían con el tiempo (DAY/NIGHT, AUTO/OPEN/CLOSED), produciendo una tabla por combinación de tags y `_time` duplicados al mapear.
- **Sí:** `HistoryRange.fromLabel` devuelve `Optional` y `GreenhouseService` traduce a `InvalidCommandException`. **No:** lanzar la excepción desde el enum (acoplaría `domain.model` → `domain.service`).
- **Sí:** `InvalidCommandException` para `range` inválido (reutiliza el 400 `INVALID_COMMAND` ya existente). **No:** una excepción específica `InvalidRangeException` con código propio (más superficie sin beneficio inmediato; se puede introducir si el frontend necesita distinguir el error).
- **Sí:** mapear con helpers `Number` null-safe (`toDouble`/`toInt`). **No:** cast directo `(Double)`: Flux devuelve `Long` para los campos enteros (`fanPwm`, `lightPwm`) y `Double` para los decimales.
- **Sí:** timestamp del `Point` desde `clock.instant()` con `WritePrecision.MS`, reutilizando el bean `Clock` de `MqttConfig` (sigue presente con `mqtt.enabled=false`).
- **No:** tocar `TelemetryDTO`/`CommandDTO`, políticas de retención de InfluxDB, ni el frontend.

## Riesgos

| Riesgo                                                                                                                                                                                 | Mitigación                                                                                                                                               |
| -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------- | ---------------------------------------------------------------------------------------------------------------- |
| `InfluxException` se asume checked y se intenta un multi-catch inválido                                                                                                                | `InfluxException extends RuntimeException`: un solo `catch (RuntimeException e)` cubre todo. Verificado en el test de resiliencia del adaptador.         |
| `mean()` sobre fields booleanos (`dhtOk`, `gateOpen`, `fanActive`, `pumpActive`) → error de runtime en InfluxDB real (`unsupported input type for mean: boolean`), invisible con mocks | Filtro explícito por los 5 `_field` numéricos **antes** de `aggregateWindow`; verificado en la prueba manual E2E (paso 9).                               |
| Las tags (`photoperiodState`, `gateMode`) generan múltiples tablas tras `pivot`                                                                                                        | `                                                                                                                                                        | > group()`colapsa el _group key_ a una sola tabla antes de`pivot`. Cubierto por el test de parseo de filas Flux. |
| `GreenhouseProperties` pasa de 2 a 3 componentes y rompe constructores de tests                                                                                                        | Actualizar `TelemetryMqttListenerTest` e `InMemoryTelemetryStoreTest` a `new GreenhouseProperties(null, mqtt, null)`; `clean compile` lo valida.         |
| `GreenhouseService` y `TelemetryMqttListener` cambian de constructor (3 args)                                                                                                          | Actualizar `GreenhouseServiceTest` y `TelemetryMqttListenerTest` con fakes de `TelemetryHistoryPort`; `clean compile` + `test` lo validan.               |
| `WriteApiBlocking` bloquea el hilo MQTT si InfluxDB está lento                                                                                                                         | `try-catch` evita la propagación; volumen de telemetría bajo (≈1 lectura/2 s). Si hiciera falta, se migra a `WriteApi` asíncrono en una spec futura.     |
| `@WebMvcTest` carga `GlobalExceptionHandler` pero no `InfluxConfig`                                                                                                                    | El bean `InfluxDBClient` no se crea en el test de capa web (slice MVC); `@MockitoBean GreenhouseService` aísla el servicio. No hay cliente que arrancar. |
| Campos enteros de Flux llegan como `Long` y un cast a `Double`/`Integer` falla                                                                                                         | Helpers `toDouble`/`toInt` con `Number` y null-safety; el test de parseo cubre campos presentes y ausentes.                                              |
| Ventanas vacías o sin lecturas de un sensor devuelven filas con campos `null`                                                                                                          | `TelemetryHistoryPoint` usa wrappers anulables; el frontend trata `null` como "sin dato".                                                                |

## Qué **no** está en esta spec

- Gráficas históricas en el frontend React Native (Expo / TanStack Query) → fase posterior de la capa cliente.
- Políticas de retención personalizadas o _downsampling_ en tareas Flux internas de InfluxDB.
- Migración a `WriteApi` asíncrono o _batching_ configurable.
- Autenticación/ACL en InfluxDB (se usa el token admin de desarrollo de `.env.example`).

Cada uno de esos puntos, si llega a implementarse, va en su propia spec.
