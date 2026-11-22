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
