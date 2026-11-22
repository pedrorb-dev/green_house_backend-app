package com.green.house.proyecto.green_house_backend_app.domain.port;

import com.green.house.proyecto.green_house_backend_app.domain.model.HistoryRange;
import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryDTO;
import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryHistoryPoint;

import java.util.List;

public interface TelemetryHistoryPort {
    void record(TelemetryDTO telemetry);
    List<TelemetryHistoryPoint> queryHistory(HistoryRange range);
}
