# Smart Greenhouse IoT — Backend (Spring Boot)

Servicio backend monolítico modular en **Java 21 + Spring Boot** encargado de recibir telemetría ambiental en tiempo real desde un microcontrolador **ESP32** vía **MQTT (Eclipse Mosquitto)**, persistir series temporales en **InfluxDB** y exponer una **API REST** para monitoreo y control remoto desde la aplicación móvil/web en **React Native (Expo)**.

---

## Arquitectura del Sistema

El backend actúa como puente desacoplado entre el hardware IoT y la aplicación cliente, manteniendo contratos JSON estrictos compartidos entre las tres capas:

```text
[ ESP32 (C++) ] ──(MQTT: greenhouse/telemetry)──▶ [ Mosquitto ]
                                                        │
[ App React Native ] ◀──(REST Polling 2s)── [ Spring Boot Backend ] ──▶ [ InfluxDB 2.7 ]
        │                                               │
        └──(POST /api/v1/greenhouse/commands)───────────┴──(MQTT: greenhouse/commands)──▶ [ ESP32 ]
```

### Organización Modular (Arquitectura Hexagonal Ligera)

```text
src/main/java/com/greenhouse/backend/
├── domain/
│   ├── model/                          # Records inmutables, sealed interfaces y constantes físicas
│   │   ├── TelemetryDTO.java
│   │   ├── CommandDTO.java
│   │   ├── PhotoperiodState.java
│   │   ├── GateMode.java
│   │   └── GreenhouseConstants.java
│   └── port/                           # Puertos (interfaces) desacoplados de infraestructura
│       ├── TelemetryStore.java         # Lectura/escritura del último estado en memoria (thread-safe)
│       ├── CommandPublisher.java       # Publicación de comandos hacia el broker MQTT
│       └── TelemetryHistoryPort.java   # Persistencia y consulta de series temporales
├── infrastructure/
│   ├── mqtt/                           # Configuración Spring Integration MQTT, inbound/outbound handlers
│   ├── influx/                         # Cliente InfluxDB 2.x, mapeo de Points y escritura asíncrona
│   └── memory/                         # Implementación en memoria con AtomicReference<TelemetryDTO>
├── api/
│   └── rest/                           # Controladores REST, CORS y @RestControllerAdvice
└── config/                             # @ConfigurationProperties tipadas (greenhouse.mqtt.*, greenhouse.influx.*)
```

---

## Stack Tecnológico y Convenciones de Código

- **Lenguaje y Runtime:** Java 21 (uso obligatorio de `record` para DTOs inmutables y `sealed interface` para uniones discriminadas).
- **Framework:** Spring Boot 3.x (Maven Wrapper `./mvnw`).
- **Mensajería IoT:** Spring Integration MQTT (`spring-integration-mqtt` + Eclipse Paho) sobre **Eclipse Mosquitto 2**.
- **Base de Datos de Series Temporales:** **InfluxDB 2.7** (`influxdb-client-java`).
- **Validación y Serialización:** Jakarta Validation (`@Valid`, `@Min`, `@Max`, `@NotNull`) y Jackson con deserialización polimórfica.
- **Infraestructura Local:** Docker Compose (`mosquitto` + `influxdb`).
- **Metodología de Desarrollo:** **Spec-Driven Development (SDD)**. Todo cambio se planifica e implementa de forma incremental mediante especificaciones técnicas (`SPEC 01`, `SPEC 02`, etc.) con criterios de aceptación verificables y compilación limpia (`./mvnw test` / `./mvnw compile`).

---

## Contratos de Datos (Paridad Estricta con Frontend y ESP32)

Cualquier modificación en los nombres de campos o tipos JSON romperá la compatibilidad con el frontend en TypeScript y el firmware del ESP32.

### 1. `TelemetryDTO` (17 campos exactos)

```json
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
```

- **`photoperiodState`:** `"DAY"` | `"NIGHT"`
- **`gateMode`:** `"AUTO"` | `"OPEN"` | `"CLOSED"`

### 2. `CommandDTO` (Polimórfico por propiedad `"type"`)

Deserializado en Java mediante `@JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "type")`:

| Valor de `"type"` | Payload JSON                                                                 | Regla / Validación                                                |
| :---------------- | :--------------------------------------------------------------------------- | :---------------------------------------------------------------- |
| `SET_FAN_PWM`     | `{ "type": "SET_FAN_PWM", "value": 238 }`                                    | Acotado (_clamp_) estrictamente a `230..245`                      |
| `SET_LIGHT_PWM`   | `{ "type": "SET_LIGHT_PWM", "value": 128 }`                                  | Acotado (_clamp_) a `0..255`                                      |
| `SET_GATE_MODE`   | `{ "type": "SET_GATE_MODE", "value": "AUTO" }`                               | `"AUTO"` \| `"OPEN"` \| `"CLOSED"`                                |
| `WATER_PUMP`      | `{ "type": "WATER_PUMP" }`                                                   | Ignorado o rechazado si hay cooldown activo                       |
| `SET_THRESHOLDS`  | `{ "type": "SET_THRESHOLDS", "targetMoisturePct": 65, "hysteresisPct": 10 }` | `targetMoisturePct` (`10..95`), `hysteresisPct` (`1..target - 1`) |

### 3. Constantes y Reglas Físicas del Hardware (`GreenhouseConstants`)

El backend aplica doble defensa sobre los límites físicos del firmware del ESP32:

- **Ventilador (`PWM`):** `FAN_MIN = 230`, `FAN_MAX = 245` (valores `>= 250` provocan caída de voltaje y reinicio en el ESP32). Durante `NIGHT`, `fanActive` es `false` pero `fanPwm` conserva su valor configurado.
- **Iluminación LED (`PWM`):** `LIGHT_MIN = 0`, `LIGHT_MAX = 255`.
- **Bomba de Riego (`PUMP`):** Duración máxima continua `MAX_RUN_SEC = 10` s; tiempo mínimo de espera entre riegos `COOLDOWN_SEC = 30` s.
- **Suelo Capacitivo (`SOIL`):** `RAW_DRY = 4000` (`0%`), `RAW_WET = 0` (`100%`), `DEFAULT_TARGET_PCT = 65`, `DEFAULT_HYSTERESIS_PCT = 10` (riego automático debajo de `target - hysteresis = 55%`).
- **Fotoperiodo (`PHOTOPERIOD`):** `DAY_HOURS = 13`, `NIGHT_HOURS = 11`.
- **Compuerta y Ultrasónico (`GATE`):** `PROXIMITY_THRESHOLD_CM = 10`, `OPEN_ANGLE_DEG = 45`, `CLOSED_ANGLE_DEG = 0`.

---

## Tópicos MQTT y Endpoints REST

### Tópicos MQTT

- **Suscripción (ESP32 → Backend):** `greenhouse/telemetry`
- **Publicación (Backend → ESP32):** `greenhouse/commands`

### API REST (`/api/v1`)

- `GET /api/v1/health` — Estado del servicio backend y verificación de conectividad.
- `GET /api/v1/greenhouse/telemetry` — Devuelve el último `TelemetryDTO` recibido (consumido cada 2 s por TanStack Query en el frontend).
- `POST /api/v1/greenhouse/commands` — Valida, normaliza (_clamp_) y publica un `CommandDTO` hacia el ESP32.
- _(Fase 2 avanzada)_ `GET /api/v1/greenhouse/telemetry/history` — Consulta de series temporales agregadas desde InfluxDB.

---

## Comandos de Desarrollo y Verificación

```bash
# 1. Levantar infraestructura local (Mosquitto + InfluxDB)
docker compose up -d

# 2. Compilar y verificar tipos/dependencias
./mvnw clean compile

# 3. Ejecutar suite de pruebas
./mvnw test

# 4. Arrancar servidor Spring Boot en local (puerto 8080)
./mvnw spring-boot:run
```

---

## Hoja de Ruta del Backend (SDD)

- [ ] **SPEC 01 — Infraestructura y Contratos:** `docker-compose.yml` (Mosquitto + InfluxDB), paquetes base, `TelemetryDTO`, `CommandDTO`, `GreenhouseConstants`, CORS para Expo Web (`8081`/`8082`) y `GET /api/v1/health`.
- [ ] **SPEC 02 — Integración MQTT y Estado en Memoria:** Suscripción a `greenhouse/telemetry`, almacén hilo-seguro en memoria con marca de tiempo de última lectura y publicador hacia `greenhouse/commands`.
- [ ] **SPEC 03 — API REST e Integración Frontend:** Endpoints `GET /telemetry` y `POST /commands` con validación y conexión real desde React Native (`api.service.ts`).
- [ ] **SPEC 04 — Persistencia Histórica con InfluxDB:** Escritura asíncrona de lecturas en InfluxDB 2.7 y endpoint de consulta histórica.
