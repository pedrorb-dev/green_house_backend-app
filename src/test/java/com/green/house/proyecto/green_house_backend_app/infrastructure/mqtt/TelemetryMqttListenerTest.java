package com.green.house.proyecto.green_house_backend_app.infrastructure.mqtt;

import com.green.house.proyecto.green_house_backend_app.config.GreenhouseProperties;
import com.green.house.proyecto.green_house_backend_app.domain.model.PhotoperiodState;
import com.green.house.proyecto.green_house_backend_app.domain.model.GateMode;
import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryDTO;
import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryHistoryPoint;
import com.green.house.proyecto.green_house_backend_app.domain.port.TelemetryHistoryPort;
import com.green.house.proyecto.green_house_backend_app.infrastructure.memory.InMemoryTelemetryStore;
import com.green.house.proyecto.green_house_backend_app.domain.model.HistoryRange;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TelemetryMqttListenerTest {

    private static final String VALID_JSON = """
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

    private static final TelemetryDTO EXPECTED = new TelemetryDTO(
        25.4, 60.0, true, 62.0, 1520,
        PhotoperiodState.DAY, 46800,
        25.0, GateMode.AUTO, false,
        true, 235, 128,
        false, 0, 65, 10
    );

    private final JsonMapper jsonMapper = JsonMapper.builder().build();
    private final InMemoryTelemetryStore store = newStore();
    private final FakeTelemetryHistoryPort historyPort = new FakeTelemetryHistoryPort();
    private final TelemetryMqttListener listener =
        new TelemetryMqttListener(jsonMapper, store, historyPort);

    private static InMemoryTelemetryStore newStore() {
        var mqtt = new GreenhouseProperties.Mqtt(
            true, "tcp://localhost:1883", "test-client",
            "greenhouse/telemetry", "greenhouse/commands", 1, 15);
        return new InMemoryTelemetryStore(
            new GreenhouseProperties(null, mqtt, null, null), Clock.fixed(Instant.parse("2026-11-22T10:00:00Z"), ZoneOffset.UTC));
    }

    @Test
    void validJsonUpdatesTheStoreAndRecordsHistory() {
        listener.onTelemetry(VALID_JSON);

        var snapshot = store.getLatestSnapshot().orElseThrow();
        assertAll(
            () -> assertEquals(EXPECTED, snapshot.telemetry()),
            () -> assertEquals(Instant.parse("2026-11-22T10:00:00Z"), snapshot.receivedAt()),
            () -> assertEquals(List.of(EXPECTED), historyPort.recorded)
        );
    }

    @Test
    void corruptJsonIsDiscardedAndLeavesStoreIntact() {
        listener.onTelemetry(VALID_JSON);
        var before = store.getLatestSnapshot().orElseThrow();

        assertDoesNotThrow(() -> listener.onTelemetry("{\"temperatureC\": 25.4, \"humidityPct\":"));

        assertAll(
            () -> assertEquals(before, store.getLatestSnapshot().orElseThrow()),
            () -> assertTrue(store.isOnline()),
            () -> assertEquals(List.of(EXPECTED), historyPort.recorded)
        );
    }

    @Test
    void corruptJsonOnEmptyStoreDoesNotThrow() {
        assertDoesNotThrow(() -> listener.onTelemetry("no es json"));

        assertAll(
            () -> assertTrue(store.getLatestSnapshot().isEmpty()),
            () -> assertTrue(historyPort.recorded.isEmpty())
        );
    }

    private static final class FakeTelemetryHistoryPort implements TelemetryHistoryPort {

        private final List<TelemetryDTO> recorded = new ArrayList<>();

        @Override
        public void record(TelemetryDTO telemetry) {
            recorded.add(telemetry);
        }

        @Override
        public List<TelemetryHistoryPoint> queryHistory(HistoryRange range) {
            return List.of();
        }
    }
}
