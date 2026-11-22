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
