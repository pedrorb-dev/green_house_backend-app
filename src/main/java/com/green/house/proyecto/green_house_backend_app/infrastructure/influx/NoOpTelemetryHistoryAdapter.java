package com.green.house.proyecto.green_house_backend_app.infrastructure.influx;

import com.green.house.proyecto.green_house_backend_app.domain.model.HistoryRange;
import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryDTO;
import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryHistoryPoint;
import com.green.house.proyecto.green_house_backend_app.domain.port.TelemetryHistoryPort;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
@ConditionalOnProperty(prefix = "greenhouse.influx", name = "enabled", havingValue = "false")
public class NoOpTelemetryHistoryAdapter implements TelemetryHistoryPort {

    @Override
    public void record(TelemetryDTO telemetry) {
        // sin operación: InfluxDB deshabilitado
    }

    @Override
    public List<TelemetryHistoryPoint> queryHistory(HistoryRange range) {
        return List.of();
    }
}
