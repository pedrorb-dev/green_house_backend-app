package com.green.house.proyecto.green_house_backend_app.domain.port;

import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryDTO;

public interface TelemetryHistoryPort {
    void record(TelemetryDTO telemetry);
}
