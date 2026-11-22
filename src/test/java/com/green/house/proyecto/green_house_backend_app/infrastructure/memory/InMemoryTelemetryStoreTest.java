package com.green.house.proyecto.green_house_backend_app.infrastructure.memory;

import com.green.house.proyecto.green_house_backend_app.config.GreenhouseProperties;
import com.green.house.proyecto.green_house_backend_app.domain.model.GateMode;
import com.green.house.proyecto.green_house_backend_app.domain.model.PhotoperiodState;
import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryDTO;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InMemoryTelemetryStoreTest {

    private static final Instant NOW = Instant.parse("2026-11-22T10:00:00Z");
    private static final int STALE_THRESHOLD_SEC = 15;

    private static TelemetryDTO telemetry() {
        return new TelemetryDTO(
            25.4, 60.0, true, 62.0, 1520,
            PhotoperiodState.DAY, 46800,
            25.0, GateMode.AUTO, false,
            true, 235, 128,
            false, 0, 65, 10
        );
    }

    private static InMemoryTelemetryStore store(Clock clock) {
        var mqtt = new GreenhouseProperties.Mqtt(
            true, "tcp://localhost:1883", "test-client",
            "greenhouse/telemetry", "greenhouse/commands", 1, STALE_THRESHOLD_SEC);
        return new InMemoryTelemetryStore(new GreenhouseProperties(null, mqtt, null, null), clock);
    }

    @Test
    void startsEmptyAndOffline() {
        var store = store(Clock.fixed(NOW, ZoneOffset.UTC));

        assertAll(
            () -> assertTrue(store.getLatest().isEmpty()),
            () -> assertTrue(store.getLatestSnapshot().isEmpty()),
            () -> assertFalse(store.isOnline())
        );
    }

    @Test
    void saveStoresTelemetryWithReceptionTimestamp() {
        var store = store(Clock.fixed(NOW, ZoneOffset.UTC));

        store.save(telemetry());

        var snapshot = store.getLatestSnapshot().orElseThrow();
        assertAll(
            () -> assertEquals(telemetry(), snapshot.telemetry()),
            () -> assertEquals(NOW, snapshot.receivedAt()),
            () -> assertEquals(telemetry(), store.getLatest().orElseThrow())
        );
    }

    @Test
    void isOnlineUntilStaleThresholdElapses() {
        var clock = new MutableClock(NOW);
        var store = store(clock);
        store.save(telemetry());

        assertTrue(store.isOnline());

        clock.advance(Duration.ofSeconds(STALE_THRESHOLD_SEC));
        assertTrue(store.isOnline(), "exactamente en el umbral sigue online");

        clock.advance(Duration.ofSeconds(1));
        assertFalse(store.isOnline(), "pasado el umbral está offline");
    }

    private static final class MutableClock extends Clock {

        private final AtomicReference<Instant> instant;

        private MutableClock(Instant start) {
            this.instant = new AtomicReference<>(start);
        }

        private void advance(Duration amount) {
            instant.updateAndGet(current -> current.plus(amount));
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant.get();
        }
    }
}
