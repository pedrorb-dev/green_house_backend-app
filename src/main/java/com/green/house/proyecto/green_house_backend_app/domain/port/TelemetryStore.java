package com.green.house.proyecto.green_house_backend_app.domain.port;

import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryDTO;

import java.util.Optional;

public interface TelemetryStore {
    Optional<TelemetryDTO> getLatest();
    void save(TelemetryDTO telemetry);
}
