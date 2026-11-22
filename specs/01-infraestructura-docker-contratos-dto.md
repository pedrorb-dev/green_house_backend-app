# SPEC 01 — Infraestructura Docker, estructura base Spring Boot y contratos DTO

> **Estado:** Implementado
> **Fecha:** 2026-11-22
> **Objetivo:** Establecer la infraestructura Docker local (Mosquitto + InfluxDB), la estructura modular base del paquete Spring Boot y los contratos DTO (`TelemetryDTO`, `CommandDTO`, `GreenhouseConstants`) con paridad estricta con el frontend y el ESP32, más el health check `GET /api/v1/health`.

## Alcance

**Dentro:**

- `docker-compose.yml` con los servicios `mosquitto` (`eclipse-mosquitto:2`) e `influxdb` (`influxdb:2.7`), más `.env.example`, su copia local `.env` y `docker/mosquitto/config/mosquitto.conf`.
- Añadir `.env` a `.gitignore` (`.env.example` sí se versiona).
- Migración de `application.properties` → `application.yml`.
- Paquetes base y clases de dominio: enums, `TelemetryDTO`, `CommandDTO` (sealed + 5 records), `GreenhouseConstants`.
- Puertos de dominio: `TelemetryStore`, `CommandPublisher`, `TelemetryHistoryPort` (solo interfaces).
- Configuración: `GreenhouseProperties` (`@ConfigurationProperties(prefix = "greenhouse")`) y `CorsConfig`.
- `api.rest`: `HealthController` (`GET /api/v1/health`) y `GlobalExceptionHandler` (`@RestControllerAdvice`).
- Tests unitarios de los contratos DTO (serialización/deserialización Jackson).

**Fuera de alcance:**

- Conexión real al broker MQTT y almacén en memoria (`AtomicReference`) → **SPEC 02**.
- Endpoints `GET /api/v1/greenhouse/telemetry` y `POST /api/v1/greenhouse/commands` → **SPEC 03**.
- Cliente InfluxDB y persistencia histórica → **SPEC 04**.

## Arquitectura y contratos

### Estructura de paquetes

Paquete base real: `com.green.house.proyecto.green_house_backend_app`.

```text
src/main/java/com/green/house/proyecto/green_house_backend_app/
├── GreenHouseBackendAppApplication.java     # existe (se le añade @ConfigurationPropertiesScan)
├── domain/
│   ├── model/
│   │   ├── PhotoperiodState.java
│   │   ├── GateMode.java
│   │   ├── TelemetryDTO.java
│   │   ├── CommandDTO.java
│   │   ├── SetFanPwm.java
│   │   ├── SetLightPwm.java
│   │   ├── SetGateMode.java
│   │   ├── WaterPump.java
│   │   ├── SetThresholds.java
│   │   └── GreenhouseConstants.java
│   └── port/
│       ├── TelemetryStore.java
│       ├── CommandPublisher.java
│       └── TelemetryHistoryPort.java
├── config/
│   ├── GreenhouseProperties.java
│   └── CorsConfig.java
├── api/
│   └── rest/
│       ├── HealthController.java
│       ├── HealthResponse.java
│       ├── GlobalExceptionHandler.java
│       └── ErrorResponse.java
└── infrastructure/
    ├── mqtt/      # reservado — SPEC 02 (sin código en esta spec)
    ├── influx/    # reservado — SPEC 04 (sin código en esta spec)
    └── memory/    # reservado — SPEC 02 (sin código en esta spec)
```

Los paquetes `infrastructure.*` se dejan vacíos a propósito (ni siquiera `.gitkeep` con código muerto): se rellenan en sus specs respectivas.

### Enums

```java
public enum PhotoperiodState { DAY, NIGHT }

public enum GateMode { AUTO, OPEN, CLOSED }
```

### `TelemetryDTO` (record inmutable, 17 campos exactos)

Los nombres y tipos JSON son los del contrato del README, compartidos con el frontend y el ESP32. **No** se renombra ni se añade/quita ningún campo.

```java
public record TelemetryDTO(
    double temperatureC,
    double humidityPct,
    boolean dhtOk,
    double soilMoisturePct,
    int soilRaw,
    PhotoperiodState photoperiodState,
    int secondsToPhotoperiodChange,
    double proximityDistanceCm,
    GateMode gateMode,
    boolean gateOpen,
    boolean fanActive,
    int fanPwm,
    int lightPwm,
    boolean pumpActive,
    int pumpCooldownRemainingSec,
    int targetMoisturePct,
    int hysteresisPct
) {}
```

`photoperiodState` serializa como `"DAY"` | `"NIGHT"` y `gateMode` como `"AUTO"` | `"OPEN"` | `"CLOSED"` (los enums usan sus nombres por defecto).

### `CommandDTO` (sealed interface, polimórfico por `"type"`)

```java
@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")
@JsonSubTypes({
    @JsonSubTypes.Type(value = SetFanPwm.class,     name = "SET_FAN_PWM"),
    @JsonSubTypes.Type(value = SetLightPwm.class,   name = "SET_LIGHT_PWM"),
    @JsonSubTypes.Type(value = SetGateMode.class,   name = "SET_GATE_MODE"),
    @JsonSubTypes.Type(value = WaterPump.class,     name = "WATER_PUMP"),
    @JsonSubTypes.Type(value = SetThresholds.class, name = "SET_THRESHOLDS")
})
public sealed interface CommandDTO
    permits SetFanPwm, SetLightPwm, SetGateMode, WaterPump, SetThresholds {}
```

Las 5 variantes como records (top-level, mismo paquete `domain.model`):

```java
@JsonTypeName("SET_FAN_PWM")
public record SetFanPwm(int value) implements CommandDTO {}

@JsonTypeName("SET_LIGHT_PWM")
public record SetLightPwm(int value) implements CommandDTO {}

@JsonTypeName("SET_GATE_MODE")
public record SetGateMode(@NotNull GateMode value) implements CommandDTO {}

@JsonTypeName("WATER_PUMP")
public record WaterPump() implements CommandDTO {}

@JsonTypeName("SET_THRESHOLDS")
public record SetThresholds(int targetMoisturePct, int hysteresisPct) implements CommandDTO {}
```

Convenciones Jackson importantes (pitfall conocido):

- `@JsonSubTypes.Type(name = "...")` controla la **deserialización** (mapeo `type` → clase).
- `@JsonTypeName("...")` controla la **serialización** (evita que Jackson emita el nombre simple de clase `SetFanPwm` en vez de `SET_FAN_PWM`).
- `WaterPump` es un record **sin componentes**: serializa como `{ "type": "WATER_PUMP" }` y deserializa desde el mismo JSON. El test de round-trip (paso 9) lo verifica explícitamente.

### `GreenhouseConstants` (clase `final`, no instanciable)

```java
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
    public static final int DAY_HOURS = 13;
    public static final int NIGHT_HOURS = 11;
    public static final int PROXIMITY_THRESHOLD_CM = 10;
    public static final int OPEN_ANGLE_DEG = 45;
    public static final int CLOSED_ANGLE_DEG = 0;
}
```

### Puertos de dominio (solo interfaces)

```java
public interface TelemetryStore {
    Optional<TelemetryDTO> getLatest();
    void save(TelemetryDTO telemetry);
}

public interface CommandPublisher {
    void publish(CommandDTO command);
}

public interface TelemetryHistoryPort {
    void record(TelemetryDTO telemetry);
}
```

### Configuración

`GreenhouseProperties` (record de configuración tipada, habilitado con `@ConfigurationPropertiesScan` en `GreenHouseBackendAppApplication`):

```java
@ConfigurationProperties(prefix = "greenhouse")
public record GreenhouseProperties(Cors cors) {
    public record Cors(List<String> allowedOriginPatterns) {}
}
```

`CorsConfig` implementa `WebMvcConfigurer` y usa `allowedOriginPatterns` (no `allowedOrigins`) porque los patrones de red local contienen comodines. El `pom.xml` no incluye Spring Security, por lo que un `@Bean CorsConfigurationSource` suelto no se aplicaría a las peticiones MVC: el registro global se hace en `addCorsMappings`.

```java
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
            .allowCredentials(true);
    }
}
```

### `api.rest` — contratos de respuesta

Los dos records de respuesta viven en `api.rest` y fijan el formato JSON tanto del health check como de los errores 400:

```java
public record HealthResponse(String status, String service, Instant timestamp) {}

public record ErrorResponse(String error, String message, Instant timestamp) {}
```

`HealthController` devuelve `HealthResponse` con `status = "UP"` y `service = "greenhouse-backend"`. El campo `timestamp` se serializa como ISO-8601: el starter `webmvc` ya registra el módulo Jackson de tipos Java 8.

`GlobalExceptionHandler` devuelve siempre `ErrorResponse` con HTTP `400 Bad Request` en sus dos manejadores, para que el frontend reciba un formato uniforme ante un `type` inválido o un fallo de validación:

```java
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorResponse> handleNotReadable(HttpMessageNotReadableException ex) {
        return ResponseEntity.badRequest()
            .body(new ErrorResponse("BAD_REQUEST", "Cuerpo JSON no legible o 'type' desconocido", Instant.now()));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ResponseEntity<ErrorResponse> handleValidation(MethodArgumentNotValidException ex) {
        return ResponseEntity.badRequest()
            .body(new ErrorResponse("VALIDATION_FAILED", "Error de validación de campos", Instant.now()));
    }
}
```

### `docker-compose.yml`

```yaml
services:
  mosquitto:
    image: eclipse-mosquitto:2
    container_name: greenhouse-mosquitto
    ports:
      - "1883:1883" # MQTT
      - "9001:9001" # WebSockets (reservado para uso futuro)
    volumes:
      - ./docker/mosquitto/config/mosquitto.conf:/mosquitto/config/mosquitto.conf:ro
    restart: unless-stopped

  influxdb:
    image: influxdb:2.7
    container_name: greenhouse-influxdb
    ports:
      - "8086:8086"
    environment:
      - DOCKER_INFLUXDB_INIT_MODE=${DOCKER_INFLUXDB_INIT_MODE}
      - DOCKER_INFLUXDB_INIT_USERNAME=${DOCKER_INFLUXDB_INIT_USERNAME}
      - DOCKER_INFLUXDB_INIT_PASSWORD=${DOCKER_INFLUXDB_INIT_PASSWORD}
      - DOCKER_INFLUXDB_INIT_ORG=${DOCKER_INFLUXDB_INIT_ORG}
      - DOCKER_INFLUXDB_INIT_BUCKET=${DOCKER_INFLUXDB_INIT_BUCKET}
      - DOCKER_INFLUXDB_INIT_ADMIN_TOKEN=${DOCKER_INFLUXDB_INIT_ADMIN_TOKEN}
    volumes:
      - influxdb-data:/var/lib/influxdb2
      - influxdb-config:/etc/influxdb2
    restart: unless-stopped

volumes:
  influxdb-data:
  influxdb-config:
```

### `docker/mosquitto/config/mosquitto.conf`

```conf
listener 1883
allow_anonymous true

listener 9001
protocol websockets
```

### `.env.example` (se versiona; `.env` va a `.gitignore`)

```dotenv
# Mosquitto
MOSQUITTO_PORT=1883
MOSQUITTO_WS_PORT=9001

# InfluxDB 2.7 (modo setup en primer arranque)
DOCKER_INFLUXDB_INIT_MODE=setup
DOCKER_INFLUXDB_INIT_USERNAME=greenhouse
DOCKER_INFLUXDB_INIT_PASSWORD=greenhouse-dev-password
DOCKER_INFLUXDB_INIT_ORG=greenhouse
DOCKER_INFLUXDB_INIT_BUCKET=greenhouse-telemetry
DOCKER_INFLUXDB_INIT_ADMIN_TOKEN=dev-only-token-change-me
```

### `application.yml` (reemplaza a `application.properties`)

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
```

El puerto queda en el default `8080` (no se fija `server.port`).

## Plan de implementación

1. **Infraestructura Docker.** Crear `docker/mosquitto/config/mosquitto.conf`, `docker-compose.yml` y `.env.example`; **copiar `.env.example` a `.env`** en la raíz del proyecto; añadir `.env` a `.gitignore`. La copia es obligatoria antes de cualquier `docker compose up -d`: `docker-compose.yml` interpola `${DOCKER_INFLUXDB_INIT_*}`, y sin `.env` esas variables llegan vacías y `influxdb:2.7` falla en la inicialización. _Verificación:_ `docker compose config` valida sin errores y `docker compose up -d` arranca InfluxDB sin errores de variables vacías.
2. **Config base.** Sustituir `application.properties` por `application.yml` (contenido anterior). _Verificación:_ `.\mvnw.cmd clean compile`.
3. **Enums y constantes.** Crear `PhotoperiodState`, `GateMode` y `GreenhouseConstants`. _Verificación:_ `.\mvnw.cmd clean compile`.
4. **`TelemetryDTO`.** Crear el record con los 17 campos. _Verificación:_ `.\mvnw.cmd clean compile`.
5. **`CommandDTO`.** Crear la sealed interface + 5 records con `@JsonTypeInfo`, `@JsonSubTypes` y `@JsonTypeName`. _Verificación:_ `.\mvnw.cmd clean compile`.
6. **Puertos.** Crear `TelemetryStore`, `CommandPublisher`, `TelemetryHistoryPort`. _Verificación:_ `.\mvnw.cmd clean compile`.
7. **Config.** Crear `GreenhouseProperties` y `CorsConfig`; añadir `@ConfigurationPropertiesScan` a `GreenHouseBackendAppApplication`. _Verificación:_ `.\mvnw.cmd clean compile`.
8. **Health + excepciones.** Crear `HealthController`, `HealthResponse`, `GlobalExceptionHandler`, `ErrorResponse`. _Verificación:_ `.\mvnw.cmd clean compile` + `.\mvnw.cmd spring-boot:run` y `curl http://localhost:8080/api/v1/health`.
9. **Tests de contratos.** Añadir tests unitarios (17 campos de `TelemetryDTO`, round-trip de las 5 variantes de `CommandDTO` incluyendo `WaterPump`, valores de `GreenhouseConstants`). _Verificación:_ `.\mvnw.cmd test`.

## Criterios de aceptación

- [ ] `.\mvnw.cmd clean compile` termina sin errores.
- [ ] `.\mvnw.cmd test` termina en verde (test de contexto + tests de contratos nuevos).
- [ ] `docker compose config` valida sin errores.
- [ ] Con `.env` creado a partir de `.env.example`, `docker compose up -d` levanta Mosquitto (puertos 1883/9001) e InfluxDB (8086) sin errores de variables vacías; `docker ps` los muestra corriendo.
- [ ] `GET http://localhost:8080/api/v1/health` devuelve `200` con `status:"UP"`, `service:"greenhouse-backend"` y `timestamp` no nulo (ISO-8601).
- [ ] Una petición con cabecera `Origin: http://localhost:8081` a `/api/v1/health` responde con `Access-Control-Allow-Origin: http://localhost:8081`.
- [ ] `TelemetryDTO` serializa exactamente los 17 campos del contrato del README, con los mismos nombres y tipos.
- [ ] `CommandDTO` deserializa y serializa las 5 variantes; `WaterPump` hace round-trip de `{ "type": "WATER_PUMP" }`.
- [ ] Existe un `.env` local copiado de `.env.example`, con las seis variables `DOCKER_INFLUXDB_INIT_*` con valores no vacíos.
- [ ] `.env` no aparece en `git status`; `.env.example` sí está versionado.

## Decisiones tomadas y descartadas

- **Sí:** paquete real `com.green.house.proyecto.green_house_backend_app`. El `com.greenhouse.backend` del README está desactualizado (manda `pom.xml`/`src`).
- **Sí:** `record` para DTOs inmutables y `sealed interface` para `CommandDTO` (obligatorio en Java 21).
- **Sí:** `@JsonTypeName` en cada subtipo además de `@JsonSubTypes.Type(name=...)`, para que la serialización emita `SET_FAN_PWM` y no `SetFanPwm`.
- **Sí:** `WaterPump` como record vacío. El riesgo de Jackson se cubre con el test de round-trip (paso 9) y, si falla, con un `@JsonCreator` estático.
- **Sí:** migrar de `application.properties` a `application.yml` (así lo pide el formato de esta spec y centraliza `greenhouse.cors.*`).
- **Sí:** `WebMvcConfigurer.addCorsMappings` en vez de un `@Bean CorsConfigurationSource`: el proyecto no incluye Spring Security y este último no se aplicaría al MVC.
- **Sí:** `allowedOriginPatterns` (no `allowedOrigins`) para soportar los comodines `192.168.*.*:*` y `10.*.*.*:*`.
- **Sí:** configurar también el `listener 9001` (WebSocket) en Mosquitto, para que el puerto expuesto tenga un listener real.
- **Sí:** copiar `.env.example` a `.env` en el paso 1, antes de cualquier `docker compose up -d`. `docker-compose.yml` interpola `${DOCKER_INFLUXDB_INIT_*}`; sin `.env` InfluxDB se inicializa con variables vacías y falla.
- **No:** añadir dependencias MQTT/InfluxDB en esta spec (van en SPEC 02/04).
- **No:** implementar los adaptadores de los puertos (memory/mqtt/influx). Solo las interfaces.
- **No:** hardcodear los orígenes CORS en el controller. Se centralizan en `greenhouse.cors.allowed-origin-patterns`.

## Riesgos

| Riesgo                                                                  | Mitigación                                                                                                                |
| ----------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------- |
| Jackson no serializa/deserializa el record vacío `WaterPump()`          | Test de round-trip en esta spec; si falla, añadir `@JsonCreator` estático o `@JsonDeserialize`.                           |
| Serialización emite `SetFanPwm` en vez de `SET_FAN_PWM`                 | Convención: todo subtipo lleva `@JsonTypeName` + `@JsonSubTypes.Type(name=...)`; cubierto por test.                       |
| Spring `OriginPattern` no soporta comodines múltiples (`192.168.*.*:*`) | Verificar con preflight real; si no matchea, sustituir por un `CorsConfigurationSource` con validación por prefijo/regex. |
| `.env` no creado antes de levantar Docker                               | El paso 1 copia `.env.example` → `.env`; el criterio de aceptación verifica que InfluxDB arranca sin variables vacías.    |
| `.env` con secretos subido al repo                                      | `.env` añadido a `.gitignore`; solo `.env.example` se versiona.                                                           |
| Divergencia de los 17 campos con frontend/ESP32                         | Test que serializa `TelemetryDTO` y compara contra el JSON del README; cambios requieren actualizar las 3 capas.          |
| `docker compose` no disponible en el entorno del dev                    | La app compila y arranca sin Docker; los contenedores solo se necesitan en SPEC 02/04.                                    |

## Qué **no** está en esta spec

- Conexión real al broker MQTT (`spring-integration-mqtt`) → **SPEC 02**.
- Almacén hilo-seguro en memoria (`AtomicReference<TelemetryDTO>`) → **SPEC 02**.
- Endpoints `GET /api/v1/greenhouse/telemetry` y `POST /api/v1/greenhouse/commands` → **SPEC 03**.
- Validación y clamp efectivos de comandos en el endpoint (los DTOs ya llevan `@NotNull`, pero no se ejerce hasta SPEC 03).
- Cliente InfluxDB y persistencia histórica → **SPEC 04**.

Cada uno de esos puntos, si llega a implementarse, va en su propia spec.
