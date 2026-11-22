package com.green.house.proyecto.green_house_backend_app.infrastructure.influx;

import com.green.house.proyecto.green_house_backend_app.config.GreenhouseProperties;
import com.green.house.proyecto.green_house_backend_app.domain.model.GateMode;
import com.green.house.proyecto.green_house_backend_app.domain.model.HistoryRange;
import com.green.house.proyecto.green_house_backend_app.domain.model.PhotoperiodState;
import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryDTO;
import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryHistoryPoint;
import com.influxdb.client.InfluxDBClient;
import com.influxdb.client.QueryApi;
import com.influxdb.client.WriteApiBlocking;
import com.influxdb.client.domain.WritePrecision;
import com.influxdb.client.write.Point;
import com.influxdb.query.FluxRecord;
import com.influxdb.query.FluxTable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class InfluxTelemetryHistoryAdapterTest {

    private static final Instant NOW = Instant.parse("2026-11-22T10:00:00Z");

    private static final TelemetryDTO TELEMETRY = new TelemetryDTO(
        25.4, 60.0, true, 62.0, 1520,
        PhotoperiodState.DAY, 46800,
        25.0, GateMode.AUTO, false,
        true, 235, 128,
        false, 0, 65, 10
    );

    private InfluxDBClient client;
    private WriteApiBlocking writeApi;
    private QueryApi queryApi;
    private InfluxTelemetryHistoryAdapter adapter;

    @BeforeEach
    void setUp() {
        client = mock(InfluxDBClient.class);
        writeApi = mock(WriteApiBlocking.class);
        queryApi = mock(QueryApi.class);
        when(client.getWriteApiBlocking()).thenReturn(writeApi);
        when(client.getQueryApi()).thenReturn(queryApi);

        var influx = new GreenhouseProperties.Influx(
            true, "http://localhost:8086", "token", "greenhouse", "greenhouse-telemetry");
        adapter = new InfluxTelemetryHistoryAdapter(
            client, new GreenhouseProperties(null, null, influx, null), Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void recordWritesPointWithMeasurementTagsFieldsAndClockTimestamp() {
        adapter.record(TELEMETRY);

        ArgumentCaptor<Point> captor = ArgumentCaptor.forClass(Point.class);
        verify(writeApi).writePoint(captor.capture());
        Point point = captor.getValue();
        String lineProtocol = point.toLineProtocol();

        assertAll(
            () -> assertTrue(lineProtocol.startsWith("greenhouse_telemetry,")),
            () -> assertTrue(lineProtocol.contains("photoperiodState=DAY")),
            () -> assertTrue(lineProtocol.contains("gateMode=AUTO")),
            () -> {
                for (String field : List.of("temperatureC", "humidityPct", "dhtOk", "soilMoisturePct",
                        "soilRaw", "secondsToPhotoperiodChange", "proximityDistanceCm", "gateOpen",
                        "fanActive", "fanPwm", "lightPwm", "pumpActive",
                        "pumpCooldownRemainingSec", "targetMoisturePct", "hysteresisPct")) {
                    assertTrue(lineProtocol.contains(field + "="), "falta el field " + field);
                }
            },
            () -> assertTrue(lineProtocol.contains("temperatureC=25.4")),
            () -> assertTrue(lineProtocol.contains("fanPwm=235")),
            () -> assertTrue(lineProtocol.contains("lightPwm=128")),
            () -> assertEquals(NOW.toEpochMilli(), point.getTime().longValue()),
            () -> assertEquals(WritePrecision.MS, point.getPrecision())
        );
    }

    @Test
    void recordDoesNotPropagateWriteFailures() {
        doThrow(new RuntimeException("influx caído")).when(writeApi).writePoint(any(Point.class));

        assertDoesNotThrow(() -> adapter.record(TELEMETRY));
    }

    @Test
    void queryHistoryMapsRowsInChronologicalOrderAndKeepsAbsentFieldsAsNull() {
        FluxRecord later = fluxRecord(NOW, 25.4, 60.0, 62.0, 128L, 235L);
        FluxRecord earlier = fluxRecord(NOW.minusSeconds(60), 26.0, null, null, null, null);
        FluxTable table = mock(FluxTable.class);
        when(table.getRecords()).thenReturn(List.of(later, earlier)); // desordenado a propósito
        when(queryApi.query(anyString())).thenReturn(List.of(table));

        List<TelemetryHistoryPoint> result = adapter.queryHistory(HistoryRange.ONE_HOUR);

        assertEquals(List.of(
            new TelemetryHistoryPoint(NOW.minusSeconds(60), 26.0, null, null, null, null),
            new TelemetryHistoryPoint(NOW, 25.4, 60.0, 62.0, 128, 235)
        ), result);
    }

    @Test
    void queryHistoryBuildsFluxWithBucketRangeFieldFilterAndPivot() {
        when(queryApi.query(anyString())).thenReturn(List.of());

        adapter.queryHistory(HistoryRange.SEVEN_DAYS);

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(queryApi).query(captor.capture());
        String flux = captor.getValue();
        assertAll(
            () -> assertTrue(flux.contains("from(bucket: \"greenhouse-telemetry\")")),
            () -> assertTrue(flux.contains("range(start: -7d)")),
            () -> assertTrue(flux.contains("aggregateWindow(every: 1h")),
            () -> assertTrue(flux.contains("group()")),
            () -> assertTrue(flux.contains("pivot(")),
            () -> assertTrue(flux.indexOf("r._field ==") < flux.indexOf("aggregateWindow"),
                "el filtro por _field debe ir antes de aggregateWindow")
        );
    }

    @Test
    void queryHistoryWrapsEngineFailures() {
        when(queryApi.query(anyString())).thenThrow(new RuntimeException("boom"));

        HistoryQueryException ex = assertThrows(HistoryQueryException.class,
            () -> adapter.queryHistory(HistoryRange.ONE_HOUR));

        assertAll(
            () -> assertTrue(ex.getMessage().contains("Error consultando el historial en InfluxDB")),
            () -> assertEquals("boom", ex.getCause().getMessage())
        );
    }

    private static FluxRecord fluxRecord(Instant time, Object temperatureC, Object humidityPct,
                                         Object soilMoisturePct, Object lightPwm, Object fanPwm) {
        FluxRecord record = mock(FluxRecord.class);
        when(record.getTime()).thenReturn(time);
        when(record.getValueByKey("temperatureC")).thenReturn(temperatureC);
        when(record.getValueByKey("humidityPct")).thenReturn(humidityPct);
        when(record.getValueByKey("soilMoisturePct")).thenReturn(soilMoisturePct);
        when(record.getValueByKey("lightPwm")).thenReturn(lightPwm);
        when(record.getValueByKey("fanPwm")).thenReturn(fanPwm);
        return record;
    }
}
