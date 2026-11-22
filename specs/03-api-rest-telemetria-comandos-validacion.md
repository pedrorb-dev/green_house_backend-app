# SPEC 03 — API REST de telemetría y comandos con validación de dominio

> **Estado:** Aprobado
> **Fecha:** 2026-11-22
> **Objetivo:** Exponer la API REST de telemetría y comandos (`GET /api/v1/greenhouse/telemetry`, `POST /api/v1/greenhouse/commands`) mediante un `GreenhouseService` de dominio que valida y normaliza comandos (clamp de PWM, reglas agronómicas y doble defensa de la bomba), ampliar el `GlobalExceptionHandler` con los mapeos 404/400/409/502 y cubrirlo con tests unitarios y de capa web (`@WebMvcTest`).

## Alcance

**Dentro:**

- Paquete `domain.service` con `GreenhouseService` (`@Service`) y tres excepciones de dominio: `TelemetryNotAvailableException`, `InvalidCommandException`, `CommandRejectedException`.
- Tres constantes agronómicas nuevas en `GreenhouseConstants`: `TARGET_MIN_PCT`, `TARGET_MAX_PCT`, `HYSTERESIS_MIN_PCT`.
- `api.rest.GreenhouseController` con `GET /api/v1/greenhouse/telemetry` (200 + cabecera `X-Device-Online`) y `POST /api/v1/greenhouse/commands` (200 con `CommandDTO` normalizado).
- Ampliación de `GlobalExceptionHandler` con cuatro manejadores nuevos (`TELEMETRY_NOT_AVAILABLE` → 404, `INVALID_COMMAND` → 400, `COMMAND_REJECTED` → 409, `MQTT_PUBLISH_ERROR` → 502).
- Tests unitarios de `GreenhouseService` y test de capa web `GreenhouseControllerTest` (`@WebMvcTest` + `MockMvc`).

**Fuera de alcance:**

- Conexión real con el frontend React Native (TanStack Query / `api.service.ts`) → capa cliente, no se toca aquí.
- Endpoint de historial `GET /api/v1/greenhouse/telemetry/history` e InfluxDB → **SPEC 04**.
- Cambios en los contratos `TelemetryDTO`/`CommandDTO` (fijados en SPEC 01 y respetados en SPEC 02).

## Arquitectura y contratos

### Estructura de archivos

Paquete base real: `com.green.house.proyecto.green_house_backend_app`.

```text
src/main/java/com/green/house/proyecto/green_house_backend_app/
├── domain/
│   ├── model/
│   │   └── GreenhouseConstants.java            # MODIFICADO — +TARGET_MIN_PCT, +TARGET_MAX_PCT, +HYSTERESIS_MIN_PCT
│   └── service/                                # NUEVO — capa de servicio de dominio
│       ├── GreenhouseService.java              # NUEVO — @Service: getTelemetry()/isDeviceOnline()/applyCommand()
│       ├── TelemetryNotAvailableException.java # NUEVO — RuntimeException
│       ├── InvalidCommandException.java        # NUEVO — RuntimeException
│       └── CommandRejectedException.java       # NUEVO — RuntimeException
├── api/
│   └── rest/
│       ├── GreenhouseController.java           # NUEVO — GET /telemetry + POST /commands
│       └── GlobalExceptionHandler.java         # MODIFICADO — +4 @ExceptionHandler
src/test/java/.../domain/service/GreenhouseServiceTest.java   # NUEVO — tests unitarios del servicio
src/test/java/.../api/rest/GreenhouseControllerTest.java      # NUEVO — @WebMvcTest + MockMvc
```

No hay cambios en `pom.xml` ni en `application.yml`: `spring-boot-starter-webmvc-test` (para `@WebMvcTest`/`MockMvc`) ya está en `pom.xml` desde SPEC 01, y `spring-boot-starter-validation` (para `@Valid`/`@NotNull`) también.

### `GreenhouseConstants` (modificado)

Se añaden las cotas agronómicas de validación (misma fuente única de verdad que el resto de constantes físicas):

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
    public static final int TARGET_MIN_PCT = 10;
    public static final int TARGET_MAX_PCT = 95;
    public static final int HYSTERESIS_MIN_PCT = 1;
    public static final int DAY_HOURS = 13;
    public static final int NIGHT_HOURS = 11;
    public static final int PROXIMITY_THRESHOLD_CM = 10;
    public static final int OPEN_ANGLE_DEG = 45;
    public static final int CLOSED_ANGLE_DEG = 0;
}
```

### Excepciones de dominio (nuevas, en `domain.service`)

Las tres extienden `RuntimeException`, igual que `MqttPublishException` (SPEC 02). Viven junto al servicio que las lanza.

```java
package com.green.house.proyecto.green_house_backend_app.domain.service;

public class TelemetryNotAvailableException extends RuntimeException {

    public TelemetryNotAvailableException() {
        super("No hay telemetría disponible: aún no se ha recibido ninguna lectura MQTT");
    }
}
```

```java
package com.green.house.proyecto.green_house_backend_app.domain.service;

public class InvalidCommandException extends RuntimeException {

    public InvalidCommandException(String message) {
        super(message);
    }
}
```

```java
package com.green.house.proyecto.green_house_backend_app.domain.service;

public class CommandRejectedException extends RuntimeException {

    public CommandRejectedException(String message) {
        super(message);
    }
}
```

### `GreenhouseService` (nuevo)

`@Service` con inyección por constructor de `TelemetryStore` y `CommandPublisher`. Desacoplado de HTTP: no importa nada de `api.rest` ni de Spring MVC. Tres métodos públicos:

```java
package com.green.house.proyecto.green_house_backend_app.domain.service;

import com.green.house.proyecto.green_house_backend_app.domain.model.CommandDTO;
import com.green.house.proyecto.green_house_backend_app.domain.model.GreenhouseConstants;
import com.green.house.proyecto.green_house_backend_app.domain.model.SetFanPwm;
import com.green.house.proyecto.green_house_backend_app.domain.model.SetGateMode;
import com.green.house.proyecto.green_house_backend_app.domain.model.SetLightPwm;
import com.green.house.proyecto.green_house_backend_app.domain.model.SetThresholds;
import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryDTO;
import com.green.house.proyecto.green_house_backend_app.domain.model.WaterPump;
import com.green.house.proyecto.green_house_backend_app.domain.port.CommandPublisher;
import com.green.house.proyecto.green_house_backend_app.domain.port.TelemetryStore;
import org.springframework.stereotype.Service;

@Service
public class GreenhouseService {

    private final TelemetryStore telemetryStore;
    private final CommandPublisher commandPublisher;

    public GreenhouseService(TelemetryStore telemetryStore, CommandPublisher commandPublisher) {
        this.telemetryStore = telemetryStore;
        this.commandPublisher = commandPublisher;
    }

    public TelemetryDTO getTelemetry() {
        return telemetryStore.getLatest()
            .orElseThrow(TelemetryNotAvailableException::new);
    }

    public boolean isDeviceOnline() {
        return telemetryStore.isOnline();
    }

    public CommandDTO applyCommand(CommandDTO command) {
        CommandDTO normalized = switch (command) {
            case SetFanPwm c -> new SetFanPwm(
                clamp(c.value(), GreenhouseConstants.FAN_MIN, GreenhouseConstants.FAN_MAX));
            case SetLightPwm c -> new SetLightPwm(
                clamp(c.value(), GreenhouseConstants.LIGHT_MIN, GreenhouseConstants.LIGHT_MAX));
            case SetGateMode c -> {
                if (c.value() == null) {
                    throw new InvalidCommandException("SET_GATE_MODE requiere un 'value' no nulo");
                }
                yield c;
            }
            case WaterPump c -> {
                // Doble defensa: solo se bloquea si existe una lectura previa de telemetría.
                telemetryStore.getLatest().ifPresent(t -> {
                    if (t.pumpActive() || t.pumpCooldownRemainingSec() > 0) {
                        throw new CommandRejectedException(
                            "La bomba ya está regando o en espera de seguridad (cooldown)");
                    }
                });
                yield c;
            }
            case SetThresholds c -> {
                validateThresholds(c);
                yield c;
            }
        };

        commandPublisher.publish(normalized);
        return normalized;
    }

    private static void validateThresholds(SetThresholds c) {
        if (c.targetMoisturePct() < GreenhouseConstants.TARGET_MIN_PCT
                || c.targetMoisturePct() > GreenhouseConstants.TARGET_MAX_PCT) {
            throw new InvalidCommandException("targetMoisturePct debe estar entre "
                + GreenhouseConstants.TARGET_MIN_PCT + " y " + GreenhouseConstants.TARGET_MAX_PCT);
        }
        if (c.hysteresisPct() < GreenhouseConstants.HYSTERESIS_MIN_PCT
                || c.hysteresisPct() > c.targetMoisturePct() - 1) {
            throw new InvalidCommandException("hysteresisPct debe estar entre "
                + GreenhouseConstants.HYSTERESIS_MIN_PCT + " y targetMoisturePct - 1");
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
```

Reglas de negocio (doble defensa en backend, idénticas al frontend):

- `SetFanPwm`: clamp estricto a `[230..245]` para proteger al ESP32 de caídas de voltaje (`>= 250`).
- `SetLightPwm`: clamp a `[0..255]`.
- `SetGateMode`: rechaza `value == null` (doble defensa del `@NotNull` ya presente en el record).
- `WaterPump`: rechaza solo si hay snapshot y `pumpActive == true` o `pumpCooldownRemainingSec > 0`; con store vacío se permite.
- `SetThresholds`: rechaza si `targetMoisturePct` fuera de `10..95` o `hysteresisPct` fuera de `1..target-1`.

El `switch` es exhaustivo sobre la sealed interface `CommandDTO` (Java 21). Los comandos clampados generan un record nuevo; el comando normalizado es el que se publica y se devuelve.

### `GreenhouseController` (nuevo)

Depende solo de `GreenhouseService`. La cabecera `X-Device-Online` sale de `isDeviceOnline()` (que delega en `TelemetryStore.isOnline()`), no del store directamente.

```java
package com.green.house.proyecto.green_house_backend_app.api.rest;

import com.green.house.proyecto.green_house_backend_app.domain.model.CommandDTO;
import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryDTO;
import com.green.house.proyecto.green_house_backend_app.domain.service.GreenhouseService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/greenhouse")
public class GreenhouseController {

    private final GreenhouseService greenhouseService;

    public GreenhouseController(GreenhouseService greenhouseService) {
        this.greenhouseService = greenhouseService;
    }

    @GetMapping("/telemetry")
    public ResponseEntity<TelemetryDTO> getTelemetry() {
        TelemetryDTO telemetry = greenhouseService.getTelemetry();
        return ResponseEntity.ok()
            .header("X-Device-Online", String.valueOf(greenhouseService.isDeviceOnline()))
            .body(telemetry);
    }

    @PostMapping("/commands")
    public CommandDTO applyCommand(@Valid @RequestBody CommandDTO command) {
        return greenhouseService.applyCommand(command);
    }
}
```

- `GET /telemetry`: 200 con el `TelemetryDTO` crudo (17 campos, sin envoltorio, paridad directa con `GreenhouseRepository.getTelemetry()` del frontend) + cabecera `X-Device-Online: true|false`. Si el store está vacío, `getTelemetry()` lanza `TelemetryNotAvailableException` y se responde 404.
- `POST /commands`: 200 con el `CommandDTO` normalizado (el cliente ve el valor efectivo tras el clamp).

### `GlobalExceptionHandler` (modificado)

Se conservan los dos manejadores existentes y se añaden cuatro. Todos devuelven `ErrorResponse(String error, String message, Instant timestamp)`.

```java
package com.green.house.proyecto.green_house_backend_app.api.rest;

import com.green.house.proyecto.green_house_backend_app.domain.service.CommandRejectedException;
import com.green.house.proyecto.green_house_backend_app.domain.service.InvalidCommandException;
import com.green.house.proyecto.green_house_backend_app.domain.service.TelemetryNotAvailableException;
import com.green.house.proyecto.green_house_backend_app.infrastructure.mqtt.MqttPublishException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.Instant;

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

    @ExceptionHandler(TelemetryNotAvailableException.class)
    ResponseEntity<ErrorResponse> handleTelemetryNotAvailable(TelemetryNotAvailableException ex) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
            .body(new ErrorResponse("TELEMETRY_NOT_AVAILABLE", ex.getMessage(), Instant.now()));
    }

    @ExceptionHandler(InvalidCommandException.class)
    ResponseEntity<ErrorResponse> handleInvalidCommand(InvalidCommandException ex) {
        return ResponseEntity.badRequest()
            .body(new ErrorResponse("INVALID_COMMAND", ex.getMessage(), Instant.now()));
    }

    @ExceptionHandler(CommandRejectedException.class)
    ResponseEntity<ErrorResponse> handleCommandRejected(CommandRejectedException ex) {
        return ResponseEntity.status(HttpStatus.CONFLICT)
            .body(new ErrorResponse("COMMAND_REJECTED", ex.getMessage(), Instant.now()));
    }

    @ExceptionHandler(MqttPublishException.class)
    ResponseEntity<ErrorResponse> handleMqttPublish(MqttPublishException ex) {
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY)
            .body(new ErrorResponse("MQTT_PUBLISH_ERROR", ex.getMessage(), Instant.now()));
    }
}
```

### Tests (enfoque)

**`GreenhouseServiceTest` (unitario, sin Spring):** instancia `GreenhouseService` con un `TelemetryStore` falso (campo `Optional<TelemetryDTO>` + `boolean online`) y un `CommandPublisher` falso que captura el comando publicado. Cubre:

- Clamp de `SetFanPwm`: `200 → 230`, `255 → 245` (y que se publica el record clampado).
- Clamp de `SetLightPwm`: `-10 → 0`, `300 → 255`.
- `WaterPump` lanza `CommandRejectedException` con `pumpActive == true` y con `pumpCooldownRemainingSec > 0`; se publica con snapshot `pumpActive == false && cooldown == 0`; se publica con store vacío.
- `SetThresholds` lanza `InvalidCommandException` para `target` fuera de `10..95` y para `hysteresis` fuera de `1..target-1`; publica un caso válido.
- `SetGateMode` con `value == null` lanza `InvalidCommandException`.
- `getTelemetry()` lanza `TelemetryNotAvailableException` con store vacío y devuelve el DTO con store poblado.

**`GreenhouseControllerTest` (capa web):** `@WebMvcTest(GreenhouseController.class)` + `@EnableConfigurationProperties(GreenhouseProperties.class)` + `@MockitoBean GreenhouseService` + `MockMvc` autoconfigurado. `@MockitoBean` (de `org.springframework.test.context.bean.override.mockito`) sustituye a `@MockBean`, eliminado en Boot 4. Cubre:

- `GET /telemetry` → 200, body JSON con los 17 campos y cabecera `X-Device-Online` (true/false según el mock de `isDeviceOnline()`).
- `GET /telemetry` con servicio que lanza `TelemetryNotAvailableException` → 404 y `error == "TELEMETRY_NOT_AVAILABLE"`.
- `POST /commands` → 200 con el `CommandDTO` normalizado devuelto por el mock.
- `POST /commands` con `InvalidCommandException` → 400 `INVALID_COMMAND`; con `CommandRejectedException` → 409 `COMMAND_REJECTED`; con `MqttPublishException` → 502 `MQTT_PUBLISH_ERROR`.
- `POST /commands` con `{ "type": "SET_GATE_MODE", "value": null }` → 400 (`VALIDATION_FAILED`, vía `@NotNull` en el record; no llega al servicio).

## Plan de implementación

1. **Constantes agronómicas.** Añadir `TARGET_MIN_PCT`, `TARGET_MAX_PCT` e `HYSTERESIS_MIN_PCT` a `GreenhouseConstants`. _Verificación:_ `.\mvnw.cmd clean compile`.
2. **Excepciones de dominio.** Crear `TelemetryNotAvailableException`, `InvalidCommandException` y `CommandRejectedException` en `domain.service`. _Verificación:_ `.\mvnw.cmd clean compile`.
3. **`GreenhouseService`.** Implementar `getTelemetry()`, `isDeviceOnline()` y `applyCommand()` (clamp + validación + publicación) con `@Service` e inyección por constructor. _Verificación:_ `.\mvnw.cmd clean compile`.
4. **`GreenhouseController`.** Crear el controlador con `GET /telemetry` (cabecera `X-Device-Online`) y `POST /commands` (`@Valid @RequestBody`). _Verificación:_ `.\mvnw.cmd clean compile`.
5. **`GlobalExceptionHandler`.** Añadir los cuatro manejadores (404/400/409/502) sin tocar los dos existentes. _Verificación:_ `.\mvnw.cmd clean compile`.
6. **Tests unitarios del servicio.** `GreenhouseServiceTest` con fakes de `TelemetryStore`/`CommandPublisher`. _Verificación:_ `.\mvnw.cmd test "-Dtest=GreenhouseServiceTest"`.
7. **Test de capa web.** `GreenhouseControllerTest` con `@WebMvcTest` + `@EnableConfigurationProperties(GreenhouseProperties.class)` + `@MockitoBean GreenhouseService` + `MockMvc`. _Verificación:_ `.\mvnw.cmd test "-Dtest=GreenhouseControllerTest"`.
8. **Prueba manual E2E (documentada).** Ver subsección siguiente.

### Prueba manual de extremo a extremo (paso 8)

```powershell
# 1. Broker local
docker compose up -d

# 2. Arrancar backend (MQTT habilitado)
.\mvnw.cmd spring-boot:run

# 3. Publicar telemetría de prueba
docker exec -it greenhouse-mosquitto mosquitto_pub -h localhost -t greenhouse/telemetry -m '{"temperatureC":25.4,"humidityPct":60.0,"dhtOk":true,"soilMoisturePct":62.0,"soilRaw":1520,"photoperiodState":"DAY","secondsToPhotoperiodChange":46800,"proximityDistanceCm":25,"gateMode":"AUTO","gateOpen":false,"fanActive":true,"fanPwm":235,"lightPwm":128,"pumpActive":false,"pumpCooldownRemainingSec":0,"targetMoisturePct":65,"hysteresisPct":10}'

# 4. GET telemetría (espera 200 + X-Device-Online: true)
curl.exe -i http://localhost:8080/api/v1/greenhouse/telemetry

# 5. POST comando (espera 200 con el valor clampado: 200 -> 230)
curl.exe -i -X POST http://localhost:8080/api/v1/greenhouse/commands -H "Content-Type: application/json" -d '{"type":"SET_FAN_PWM","value":200}'
```

## Criterios de aceptación

- [ ] `.\mvnw.cmd clean compile` termina sin errores.
- [ ] `.\mvnw.cmd test` termina en verde con Mosquitto/Docker apagado.
- [ ] `GreenhouseConstants` expone `TARGET_MIN_PCT=10`, `TARGET_MAX_PCT=95` e `HYSTERESIS_MIN_PCT=1`.
- [ ] `GreenhouseService.getTelemetry()` devuelve el último `TelemetryDTO` y lanza `TelemetryNotAvailableException` con store vacío.
- [ ] `applyCommand(new SetFanPwm(...))` clampa `200 → 230` y `255 → 245`, y publica el record clampado.
- [ ] `applyCommand(new SetLightPwm(...))` clampa `-10 → 0` y `300 → 255`.
- [ ] `applyCommand(new WaterPump())` lanza `CommandRejectedException` con `pumpActive==true` o `pumpCooldownRemainingSec>0`; se publica con snapshot válido y con store vacío.
- [ ] `applyCommand(new SetThresholds(...))` lanza `InvalidCommandException` si `targetMoisturePct` fuera de `10..95` o `hysteresisPct` fuera de `1..target-1`.
- [ ] `applyCommand(new SetGateMode(null))` lanza `InvalidCommandException`.
- [ ] `GET /api/v1/greenhouse/telemetry` responde `200` con el JSON exacto de `TelemetryDTO` (17 campos, sin envoltorio) y cabecera `X-Device-Online` `true`/`false`.
- [ ] `POST /api/v1/greenhouse/commands` responde `200` con el `CommandDTO` normalizado (valor efectivo tras el clamp).
- [ ] `TelemetryNotAvailableException` → `404` `TELEMETRY_NOT_AVAILABLE`; `InvalidCommandException` → `400` `INVALID_COMMAND`; `CommandRejectedException` → `409` `COMMAND_REJECTED`; `MqttPublishException` → `502` `MQTT_PUBLISH_ERROR` (formato `ErrorResponse` uniforme).

## Decisiones tomadas y descartadas

- **Sí:** capa en `domain.service` (extiende la capa hexagonal `domain/` existente; no se introduce una capa top-level `application`). **No:** `application`.
- **Sí:** un único `GreenhouseService` con `getTelemetry()`/`isDeviceOnline()`/`applyCommand()`. **No:** `GreenhouseTelemetryService` + `GreenhouseCommandService` (indirección sin beneficio aquí).
- **Sí:** excepciones de dominio en `domain.service`, junto al servicio que las lanza (mismo criterio que `MqttPublishException` en `infrastructure.mqtt`). Las tres extienden `RuntimeException`.
- **Sí:** añadir `TARGET_MIN_PCT`, `TARGET_MAX_PCT`, `HYSTERESIS_MIN_PCT` a `GreenhouseConstants`. **No:** literales mágicos `10`/`95`/`1` dentro del servicio (rompería la fuente única de verdad de SPEC 01).
- **Sí:** `WATER_PUMP` permitido con store vacío; la doble defensa solo se aplica si existe snapshot (interpretación literal de "verificar contra `getLatest()` (si existe snapshot)").
- **Sí:** el controller depende solo de `GreenhouseService`; `isDeviceOnline()` delega en `TelemetryStore.isOnline()`. **No:** inyectar `TelemetryStore` directamente en el controller (rompe la capa).
- **Sí:** clamp con `Math.max(min, Math.min(max, value))`; los comandos clampados generan un record nuevo y ese es el que se publica/devuelve.
- **Sí:** `@MockitoBean` (Boot 4 eliminó `@MockBean`/`@SpyBean`). **No:** `@MockBean`.
- **Sí:** `@EnableConfigurationProperties(GreenhouseProperties.class)` en el test de capa web, porque `@WebMvcTest` incluye `CorsConfig` (es `WebMvcConfigurer`) y este necesita `GreenhouseProperties`.
- **Sí:** doble validación de `SetGateMode`: `@NotNull` en el record (a nivel HTTP → 400 `VALIDATION_FAILED`) + comprobación en el servicio (doble defensa, ejercitada en test unitario).
- **No:** tocar los contratos `TelemetryDTO`/`CommandDTO` ni los puertos (SPEC 01/02 los fijan).
- **No:** frontend React Native, historial InfluxDB ni autenticación MQTT (fuera de esta spec).

## Riesgos

| Riesgo                                                                                                      | Mitigación                                                                                                                                             |
| ----------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------ |
| `@MockBean` no existe en Boot 4 (sustituido por `@MockitoBean`)                                             | Se usa `org.springframework.test.context.bean.override.mockito.MockitoBean`; el `@WebMvcTest` en verde lo valida.                                      |
| `@WebMvcTest` incluye `CorsConfig` (WebMvcConfigurer) pero no registra `GreenhouseProperties` por sí solo   | `@EnableConfigurationProperties(GreenhouseProperties.class)` en el test de capa web; criterio de aceptación con el test en verde.                      |
| `@Valid` sobre `CommandDTO` polimórfico: validar el subtipo concreto                                        | `@Valid` valida la instancia deserializada; `@NotNull` en `SetGateMode.value` se dispara. La doble defensa del servicio cubre el resto de reglas.      |
| Campo `value` ausente en `SET_GATE_MODE` (o primitivos ausentes) — Jackson inyecta `null`/`0` según el caso | El resultado es 400 (`VALIDATION_FAILED` o `BAD_REQUEST`) con `ErrorResponse` uniforme; la regla de negocio no depende de ese matiz.                   |
| Jackson 3 vs Jackson 2 en el test de capa web (mapper equivocado)                                           | No se instancia `ObjectMapper` manualmente; `@WebMvcTest` usa el auto-configurado y el body se verifica con `jsonPath`/`JsonMapper` (`tools.jackson`). |
| Publicación MQTT síncrona bloquea el hilo HTTP si el broker no responde                                     | `MqttPublishException` → 502 mapeado; volumen de comandos bajo. Riesgo heredado de SPEC 02 (`setAsync(false)`).                                        |
| Telemetría existente pero stale: `GET /telemetry` devuelve 200 con `X-Device-Online: false`                 | Comportamiento intencionado (la cabecera informa frescura, no validez del body); cubierto por test.                                                    |

## Qué **no** está en esta spec

- Conexión real con el frontend React Native (`api.service.ts` / TanStack Query) → capa cliente.
- Endpoint `GET /api/v1/greenhouse/telemetry/history` e implementación de `TelemetryHistoryPort` con InfluxDB 2.7 → **SPEC 04**.
- Nuevos comandos o cambios en los contratos `TelemetryDTO`/`CommandDTO`.
- Autenticación/ACL en Mosquitto (`allow_anonymous true` se mantiene para desarrollo).

Cada uno de esos puntos, si llega a implementarse, va en su propia spec.
