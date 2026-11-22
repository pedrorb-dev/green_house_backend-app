package com.green.house.proyecto.green_house_backend_app.infrastructure.influx;

import com.green.house.proyecto.green_house_backend_app.config.GreenhouseProperties;
import com.green.house.proyecto.green_house_backend_app.domain.model.HistoryRange;
import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryDTO;
import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryHistoryPoint;
import com.green.house.proyecto.green_house_backend_app.domain.port.TelemetryHistoryPort;
import com.influxdb.client.InfluxDBClient;
import com.influxdb.client.domain.WritePrecision;
import com.influxdb.client.write.Point;
import com.influxdb.query.FluxRecord;
import com.influxdb.query.FluxTable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.Comparator;
import java.util.List;

@Component
@ConditionalOnProperty(prefix = "greenhouse.influx", name = "enabled",
        havingValue = "true", matchIfMissing = true)
public class InfluxTelemetryHistoryAdapter implements TelemetryHistoryPort {

    private static final Logger log = LoggerFactory.getLogger(InfluxTelemetryHistoryAdapter.class);
    private static final String MEASUREMENT = "greenhouse_telemetry";

    private final InfluxDBClient client;
    private final String bucket;
    private final Clock clock;

    public InfluxTelemetryHistoryAdapter(
            InfluxDBClient client, GreenhouseProperties properties, Clock clock) {
        this.client = client;
        this.bucket = properties.influx().bucket();
        this.clock = clock;
    }

    @Override
    public void record(TelemetryDTO telemetry) {
        Point point = Point.measurement(MEASUREMENT)
            .addTag("photoperiodState", telemetry.photoperiodState().name())
            .addTag("gateMode", telemetry.gateMode().name())
            .addField("temperatureC", telemetry.temperatureC())
            .addField("humidityPct", telemetry.humidityPct())
            .addField("dhtOk", telemetry.dhtOk())
            .addField("soilMoisturePct", telemetry.soilMoisturePct())
            .addField("soilRaw", telemetry.soilRaw())
            .addField("secondsToPhotoperiodChange", telemetry.secondsToPhotoperiodChange())
            .addField("proximityDistanceCm", telemetry.proximityDistanceCm())
            .addField("gateOpen", telemetry.gateOpen())
            .addField("fanActive", telemetry.fanActive())
            .addField("fanPwm", telemetry.fanPwm())
            .addField("lightPwm", telemetry.lightPwm())
            .addField("pumpActive", telemetry.pumpActive())
            .addField("pumpCooldownRemainingSec", telemetry.pumpCooldownRemainingSec())
            .addField("targetMoisturePct", telemetry.targetMoisturePct())
            .addField("hysteresisPct", telemetry.hysteresisPct())
            .time(clock.instant(), WritePrecision.MS);

        try {
            client.getWriteApiBlocking().writePoint(point);
        } catch (RuntimeException e) {
            // InfluxException extiende RuntimeException. Un fallo de escritura
            // (InfluxDB caído o lento) no debe interrumpir la telemetría en memoria.
            log.warn("No se pudo escribir la telemetría en InfluxDB: {}", e.getMessage());
        }
    }

    @Override
    public List<TelemetryHistoryPoint> queryHistory(HistoryRange range) {
        String flux = """
            from(bucket: "%s")
              |> range(start: %s)
              |> filter(fn: (r) => r._measurement == "greenhouse_telemetry")
              |> filter(fn: (r) => r._field == "temperatureC" or r._field == "humidityPct" or r._field == "soilMoisturePct" or r._field == "lightPwm" or r._field == "fanPwm")
              |> aggregateWindow(every: %s, fn: mean, createEmpty: false)
              |> group()
              |> pivot(rowKey: ["_time"], columnKey: ["_field"], valueColumn: "_value")
            """.formatted(bucket, range.start(), range.window());

        try {
            List<FluxTable> tables = client.getQueryApi().query(flux);
            return tables.stream()
                .flatMap(table -> table.getRecords().stream())
                .map(InfluxTelemetryHistoryAdapter::toHistoryPoint)
                .sorted(Comparator.comparing(TelemetryHistoryPoint::timestamp))
                .toList();
        } catch (RuntimeException e) {
            throw new HistoryQueryException(
                "Error consultando el historial en InfluxDB: " + e.getMessage(), e);
        }
    }

    private static TelemetryHistoryPoint toHistoryPoint(FluxRecord record) {
        return new TelemetryHistoryPoint(
            record.getTime(),
            toDouble(record.getValueByKey("temperatureC")),
            toDouble(record.getValueByKey("humidityPct")),
            toDouble(record.getValueByKey("soilMoisturePct")),
            toInt(record.getValueByKey("lightPwm")),
            toInt(record.getValueByKey("fanPwm"))
        );
    }

    private static Double toDouble(Object value) {
        return value == null ? null : ((Number) value).doubleValue();
    }

    private static Integer toInt(Object value) {
        return value == null ? null : ((Number) value).intValue();
    }
}
