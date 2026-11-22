package com.green.house.proyecto.green_house_backend_app.api.rest;

import com.green.house.proyecto.green_house_backend_app.domain.model.GateMode;
import com.green.house.proyecto.green_house_backend_app.domain.model.PhotoperiodState;
import com.green.house.proyecto.green_house_backend_app.domain.model.SetFanPwm;
import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryDTO;
import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryHistoryPoint;
import com.green.house.proyecto.green_house_backend_app.domain.service.CommandRejectedException;
import com.green.house.proyecto.green_house_backend_app.domain.service.GreenhouseService;
import com.green.house.proyecto.green_house_backend_app.domain.service.InvalidCommandException;
import com.green.house.proyecto.green_house_backend_app.domain.service.TelemetryNotAvailableException;
import com.green.house.proyecto.green_house_backend_app.infrastructure.influx.HistoryQueryException;
import com.green.house.proyecto.green_house_backend_app.infrastructure.mqtt.MqttPublishException;
import com.green.house.proyecto.green_house_backend_app.config.GreenhouseProperties;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(GreenhouseController.class)
@EnableConfigurationProperties(GreenhouseProperties.class)
class GreenhouseControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private GreenhouseService greenhouseService;

    @Test
    void getTelemetryReturnsDtoAndDeviceOnlineHeader() throws Exception {
        when(greenhouseService.getTelemetry()).thenReturn(telemetry());
        when(greenhouseService.isDeviceOnline()).thenReturn(true);

        mockMvc.perform(get("/api/v1/greenhouse/telemetry"))
            .andExpect(status().isOk())
            .andExpect(header().string("X-Device-Online", "true"))
            .andExpect(jsonPath("$.temperatureC").value(25.4))
            .andExpect(jsonPath("$.humidityPct").value(60.0))
            .andExpect(jsonPath("$.dhtOk").value(true))
            .andExpect(jsonPath("$.soilMoisturePct").value(62.0))
            .andExpect(jsonPath("$.soilRaw").value(1520))
            .andExpect(jsonPath("$.photoperiodState").value("DAY"))
            .andExpect(jsonPath("$.secondsToPhotoperiodChange").value(46800))
            .andExpect(jsonPath("$.proximityDistanceCm").value(25.0))
            .andExpect(jsonPath("$.gateMode").value("AUTO"))
            .andExpect(jsonPath("$.gateOpen").value(false))
            .andExpect(jsonPath("$.fanActive").value(true))
            .andExpect(jsonPath("$.fanPwm").value(235))
            .andExpect(jsonPath("$.lightPwm").value(128))
            .andExpect(jsonPath("$.pumpActive").value(false))
            .andExpect(jsonPath("$.pumpCooldownRemainingSec").value(0))
            .andExpect(jsonPath("$.targetMoisturePct").value(65))
            .andExpect(jsonPath("$.hysteresisPct").value(10));
    }

    @Test
    void getTelemetryReturnsOfflineHeaderWhenDeviceOffline() throws Exception {
        when(greenhouseService.getTelemetry()).thenReturn(telemetry());
        when(greenhouseService.isDeviceOnline()).thenReturn(false);

        mockMvc.perform(get("/api/v1/greenhouse/telemetry"))
            .andExpect(status().isOk())
            .andExpect(header().string("X-Device-Online", "false"));
    }

    @Test
    void getTelemetryReturns404WhenNotAvailable() throws Exception {
        when(greenhouseService.getTelemetry()).thenThrow(new TelemetryNotAvailableException());

        mockMvc.perform(get("/api/v1/greenhouse/telemetry"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.error").value("TELEMETRY_NOT_AVAILABLE"));
    }

    @Test
    void postCommandReturnsNormalizedCommand() throws Exception {
        when(greenhouseService.applyCommand(any())).thenReturn(new SetFanPwm(230));

        mockMvc.perform(post("/api/v1/greenhouse/commands")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"type\":\"SET_FAN_PWM\",\"value\":200}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.type").value("SET_FAN_PWM"))
            .andExpect(jsonPath("$.value").value(230));
    }

    @Test
    void postCommandReturns400WhenInvalidCommand() throws Exception {
        when(greenhouseService.applyCommand(any()))
            .thenThrow(new InvalidCommandException("comando inválido"));

        mockMvc.perform(post("/api/v1/greenhouse/commands")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"type\":\"SET_FAN_PWM\",\"value\":200}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error").value("INVALID_COMMAND"));
    }

    @Test
    void postCommandReturns409WhenCommandRejected() throws Exception {
        when(greenhouseService.applyCommand(any()))
            .thenThrow(new CommandRejectedException("bomba en cooldown"));

        mockMvc.perform(post("/api/v1/greenhouse/commands")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"type\":\"WATER_PUMP\"}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error").value("COMMAND_REJECTED"));
    }

    @Test
    void postCommandReturns502WhenMqttPublishFails() throws Exception {
        when(greenhouseService.applyCommand(any()))
            .thenThrow(new MqttPublishException("mqtt down", new RuntimeException("cause")));

        mockMvc.perform(post("/api/v1/greenhouse/commands")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"type\":\"WATER_PUMP\"}"))
            .andExpect(status().isBadGateway())
            .andExpect(jsonPath("$.error").value("MQTT_PUBLISH_ERROR"));
    }

    @Test
    void postSetGateModeWithNullValueReturns400ValidationFailed() throws Exception {
        mockMvc.perform(post("/api/v1/greenhouse/commands")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"type\":\"SET_GATE_MODE\",\"value\":null}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));
    }

    @Test
    void getHistoryReturnsPointList() throws Exception {
        when(greenhouseService.getHistory("1h")).thenReturn(List.of(
            new TelemetryHistoryPoint(
                Instant.parse("2026-11-22T10:00:00Z"), 25.4, 60.0, 62.0, 128, 235)));

        mockMvc.perform(get("/api/v1/greenhouse/telemetry/history"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].temperatureC").value(25.4))
            .andExpect(jsonPath("$[0].soilMoisturePct").value(62.0))
            .andExpect(jsonPath("$[0].lightPwm").value(128))
            .andExpect(jsonPath("$[0].fanPwm").value(235));
    }

    @Test
    void getHistoryReturns400ForInvalidRange() throws Exception {
        when(greenhouseService.getHistory("99d"))
            .thenThrow(new InvalidCommandException("range inválido: 99d"));

        mockMvc.perform(get("/api/v1/greenhouse/telemetry/history").param("range", "99d"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error").value("INVALID_COMMAND"));
    }

    @Test
    void getHistoryReturns502WhenInfluxQueryFails() throws Exception {
        when(greenhouseService.getHistory("1h"))
            .thenThrow(new HistoryQueryException("influx down", new RuntimeException("cause")));

        mockMvc.perform(get("/api/v1/greenhouse/telemetry/history").param("range", "1h"))
            .andExpect(status().isBadGateway())
            .andExpect(jsonPath("$.error").value("INFLUX_QUERY_ERROR"));
    }

    private static TelemetryDTO telemetry() {
        return new TelemetryDTO(
            25.4,
            60.0,
            true,
            62.0,
            1520,
            PhotoperiodState.DAY,
            46800,
            25.0,
            GateMode.AUTO,
            false,
            true,
            235,
            128,
            false,
            0,
            65,
            10
        );
    }
}
