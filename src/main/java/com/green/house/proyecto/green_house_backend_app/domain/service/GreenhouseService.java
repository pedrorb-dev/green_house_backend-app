package com.green.house.proyecto.green_house_backend_app.domain.service;

import com.green.house.proyecto.green_house_backend_app.domain.model.CommandDTO;
import com.green.house.proyecto.green_house_backend_app.domain.model.GreenhouseConstants;
import com.green.house.proyecto.green_house_backend_app.domain.model.HistoryRange;
import com.green.house.proyecto.green_house_backend_app.domain.model.SetFanPwm;
import com.green.house.proyecto.green_house_backend_app.domain.model.SetGateMode;
import com.green.house.proyecto.green_house_backend_app.domain.model.SetLightPwm;
import com.green.house.proyecto.green_house_backend_app.domain.model.SetThresholds;
import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryDTO;
import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryHistoryPoint;
import com.green.house.proyecto.green_house_backend_app.domain.model.WaterPump;
import com.green.house.proyecto.green_house_backend_app.domain.port.CommandPublisher;
import com.green.house.proyecto.green_house_backend_app.domain.port.TelemetryHistoryPort;
import com.green.house.proyecto.green_house_backend_app.domain.port.TelemetryStore;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class GreenhouseService {

    private final TelemetryStore telemetryStore;
    private final CommandPublisher commandPublisher;
    private final TelemetryHistoryPort telemetryHistoryPort;

    public GreenhouseService(TelemetryStore telemetryStore,
                             CommandPublisher commandPublisher,
                             TelemetryHistoryPort telemetryHistoryPort) {
        this.telemetryStore = telemetryStore;
        this.commandPublisher = commandPublisher;
        this.telemetryHistoryPort = telemetryHistoryPort;
    }

    public TelemetryDTO getTelemetry() {
        return telemetryStore.getLatest()
            .orElseThrow(TelemetryNotAvailableException::new);
    }

    public boolean isDeviceOnline() {
        return telemetryStore.isOnline();
    }

    public List<TelemetryHistoryPoint> getHistory(String rawRange) {
        HistoryRange range = HistoryRange.fromLabel(rawRange)
            .orElseThrow(() -> new InvalidCommandException(
                "range inválido: " + rawRange + " (valores válidos: 1h, 6h, 24h, 7d)"));
        return telemetryHistoryPort.queryHistory(range);
    }

    public CommandDTO applyCommand(CommandDTO command) {
        CommandDTO normalized = switch (command) {
            case SetFanPwm c -> new SetFanPwm(
                clamp(c.value(), GreenhouseConstants.FAN_MIN, GreenhouseConstants.FAN_MAX));
            case SetLightPwm c -> new SetLightPwm(
                clamp(c.value(), GreenhouseConstants.LIGHT_MIN, GreenhouseConstants.LIGHT_MAX));
            case SetGateMode c -> {
                if (c.value() == null) {
                    throw new InvalidCommandException("SET_GATE_MODE requiere un 'value' no nulo");
                }
                yield c;
            }
            case WaterPump c -> {
                // Doble defensa: solo se bloquea si existe una lectura previa de telemetría.
                telemetryStore.getLatest().ifPresent(t -> {
                    if (t.pumpActive() || t.pumpCooldownRemainingSec() > 0) {
                        throw new CommandRejectedException(
                            "La bomba ya está regando o en espera de seguridad (cooldown)");
                    }
                });
                yield c;
            }
            case SetThresholds c -> {
                validateThresholds(c);
                yield c;
            }
        };

        commandPublisher.publish(normalized);
        return normalized;
    }

    private static void validateThresholds(SetThresholds c) {
        if (c.targetMoisturePct() < GreenhouseConstants.TARGET_MIN_PCT
                || c.targetMoisturePct() > GreenhouseConstants.TARGET_MAX_PCT) {
            throw new InvalidCommandException("targetMoisturePct debe estar entre "
                + GreenhouseConstants.TARGET_MIN_PCT + " y " + GreenhouseConstants.TARGET_MAX_PCT);
        }
        if (c.hysteresisPct() < GreenhouseConstants.HYSTERESIS_MIN_PCT
                || c.hysteresisPct() > c.targetMoisturePct() - 1) {
            throw new InvalidCommandException("hysteresisPct debe estar entre "
                + GreenhouseConstants.HYSTERESIS_MIN_PCT + " y targetMoisturePct - 1");
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
