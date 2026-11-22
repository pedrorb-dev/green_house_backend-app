package com.green.house.proyecto.green_house_backend_app.domain.service;

import com.green.house.proyecto.green_house_backend_app.domain.model.CommandDTO;
import com.green.house.proyecto.green_house_backend_app.domain.model.GateMode;
import com.green.house.proyecto.green_house_backend_app.domain.model.HistoryRange;
import com.green.house.proyecto.green_house_backend_app.domain.model.PhotoperiodState;
import com.green.house.proyecto.green_house_backend_app.domain.model.SetFanPwm;
import com.green.house.proyecto.green_house_backend_app.domain.model.SetGateMode;
import com.green.house.proyecto.green_house_backend_app.domain.model.SetLightPwm;
import com.green.house.proyecto.green_house_backend_app.domain.model.SetThresholds;
import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryDTO;
import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryHistoryPoint;
import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetrySnapshot;
import com.green.house.proyecto.green_house_backend_app.domain.model.WaterPump;
import com.green.house.proyecto.green_house_backend_app.domain.port.CommandPublisher;
import com.green.house.proyecto.green_house_backend_app.domain.port.TelemetryHistoryPort;
import com.green.house.proyecto.green_house_backend_app.domain.port.TelemetryStore;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GreenhouseServiceTest {

    @Test
    void getTelemetryReturnsDtoWhenPresent() {
        TelemetryDTO telemetry = telemetry(false, 0);
        FakeTelemetryStore store = new FakeTelemetryStore(Optional.of(telemetry), true);
        FakeCommandPublisher publisher = new FakeCommandPublisher();
        GreenhouseService service = service(store, publisher);

        TelemetryDTO result = service.getTelemetry();

        assertSame(telemetry, result);
    }

    @Test
    void getTelemetryThrowsWhenStoreEmpty() {
        GreenhouseService service = service(
            new FakeTelemetryStore(Optional.empty(), false),
            new FakeCommandPublisher());

        assertThrows(TelemetryNotAvailableException.class, service::getTelemetry);
    }

    @Test
    void isDeviceOnlineDelegatesToStore() {
        GreenhouseService online = service(
            new FakeTelemetryStore(Optional.empty(), true),
            new FakeCommandPublisher());
        GreenhouseService offline = service(
            new FakeTelemetryStore(Optional.empty(), false),
            new FakeCommandPublisher());

        assertTrue(online.isDeviceOnline());
        assertFalse(offline.isDeviceOnline());
    }

    @Test
    void setFanPwmClampsLowAndPublishesNormalizedCommand() {
        FakeCommandPublisher publisher = new FakeCommandPublisher();
        GreenhouseService service = service(emptyStore(), publisher);

        CommandDTO result = service.applyCommand(new SetFanPwm(200));

        assertEquals(new SetFanPwm(230), result);
        assertEquals(new SetFanPwm(230), publisher.lastPublished);
    }

    @Test
    void setFanPwmClampsHighAndPublishesNormalizedCommand() {
        FakeCommandPublisher publisher = new FakeCommandPublisher();
        GreenhouseService service = service(emptyStore(), publisher);

        CommandDTO result = service.applyCommand(new SetFanPwm(255));

        assertEquals(new SetFanPwm(245), result);
        assertEquals(new SetFanPwm(245), publisher.lastPublished);
    }

    @Test
    void setLightPwmClampsLowAndHigh() {
        FakeCommandPublisher lowPublisher = new FakeCommandPublisher();
        GreenhouseService lowService = service(emptyStore(), lowPublisher);
        CommandDTO lowResult = lowService.applyCommand(new SetLightPwm(-10));

        FakeCommandPublisher highPublisher = new FakeCommandPublisher();
        GreenhouseService highService = service(emptyStore(), highPublisher);
        CommandDTO highResult = highService.applyCommand(new SetLightPwm(300));

        assertEquals(new SetLightPwm(0), lowResult);
        assertEquals(new SetLightPwm(0), lowPublisher.lastPublished);
        assertEquals(new SetLightPwm(255), highResult);
        assertEquals(new SetLightPwm(255), highPublisher.lastPublished);
    }

    @Test
    void waterPumpRejectedWhenPumpActive() {
        FakeCommandPublisher publisher = new FakeCommandPublisher();
        GreenhouseService service = service(
            new FakeTelemetryStore(Optional.of(telemetry(true, 0)), true),
            publisher);

        assertThrows(CommandRejectedException.class, () -> service.applyCommand(new WaterPump()));
        assertEquals(null, publisher.lastPublished);
    }

    @Test
    void waterPumpRejectedWhenCooldownRemaining() {
        FakeCommandPublisher publisher = new FakeCommandPublisher();
        GreenhouseService service = service(
            new FakeTelemetryStore(Optional.of(telemetry(false, 12)), true),
            publisher);

        assertThrows(CommandRejectedException.class, () -> service.applyCommand(new WaterPump()));
        assertEquals(null, publisher.lastPublished);
    }

    @Test
    void waterPumpPublishedWhenSnapshotAllowsIt() {
        FakeCommandPublisher publisher = new FakeCommandPublisher();
        GreenhouseService service = service(
            new FakeTelemetryStore(Optional.of(telemetry(false, 0)), true),
            publisher);
        WaterPump command = new WaterPump();

        CommandDTO result = service.applyCommand(command);

        assertSame(command, result);
        assertSame(command, publisher.lastPublished);
    }

    @Test
    void waterPumpPublishedWhenStoreEmpty() {
        FakeCommandPublisher publisher = new FakeCommandPublisher();
        GreenhouseService service = service(emptyStore(), publisher);
        WaterPump command = new WaterPump();

        CommandDTO result = service.applyCommand(command);

        assertSame(command, result);
        assertSame(command, publisher.lastPublished);
    }

    @Test
    void setThresholdsRejectsTargetOutOfRange() {
        GreenhouseService service = service(emptyStore(), new FakeCommandPublisher());

        assertThrows(InvalidCommandException.class,
            () -> service.applyCommand(new SetThresholds(9, 5)));
        assertThrows(InvalidCommandException.class,
            () -> service.applyCommand(new SetThresholds(96, 5)));
    }

    @Test
    void setThresholdsRejectsHysteresisOutOfRange() {
        GreenhouseService service = service(emptyStore(), new FakeCommandPublisher());

        assertThrows(InvalidCommandException.class,
            () -> service.applyCommand(new SetThresholds(65, 0)));
        assertThrows(InvalidCommandException.class,
            () -> service.applyCommand(new SetThresholds(65, 65)));
    }

    @Test
    void setThresholdsPublishesValidCommand() {
        FakeCommandPublisher publisher = new FakeCommandPublisher();
        GreenhouseService service = service(emptyStore(), publisher);
        SetThresholds command = new SetThresholds(65, 10);

        CommandDTO result = service.applyCommand(command);

        assertSame(command, result);
        assertSame(command, publisher.lastPublished);
    }

    @Test
    void setGateModeRejectsNullValue() {
        FakeCommandPublisher publisher = new FakeCommandPublisher();
        GreenhouseService service = service(emptyStore(), publisher);

        assertThrows(InvalidCommandException.class,
            () -> service.applyCommand(new SetGateMode(null)));
        assertEquals(null, publisher.lastPublished);
    }

    @Test
    void getHistoryDelegatesWithTheParsedRange() {
        List<TelemetryHistoryPoint> points = List.of(
            new TelemetryHistoryPoint(Instant.EPOCH, 25.4, 60.0, 62.0, 128, 235));
        FakeTelemetryHistoryPort historyPort = new FakeTelemetryHistoryPort(points);
        GreenhouseService service = new GreenhouseService(
            emptyStore(), new FakeCommandPublisher(), historyPort);

        for (String label : List.of("1h", "6h", "24h", "7d")) {
            assertSame(points, service.getHistory(label), label);
            assertEquals(HistoryRange.fromLabel(label).orElseThrow(), historyPort.lastRange, label);
        }
    }

    @Test
    void getHistoryRejectsInvalidRange() {
        FakeTelemetryHistoryPort historyPort = new FakeTelemetryHistoryPort();
        GreenhouseService service = new GreenhouseService(
            emptyStore(), new FakeCommandPublisher(), historyPort);

        assertThrows(InvalidCommandException.class, () -> service.getHistory("99d"));
        assertEquals(null, historyPort.lastRange);
    }

    private static GreenhouseService service(TelemetryStore store, CommandPublisher publisher) {
        return new GreenhouseService(store, publisher, new FakeTelemetryHistoryPort());
    }

    private static FakeTelemetryStore emptyStore() {
        return new FakeTelemetryStore(Optional.empty(), false);
    }

    private static TelemetryDTO telemetry(boolean pumpActive, int pumpCooldownRemainingSec) {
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
            pumpActive,
            pumpCooldownRemainingSec,
            65,
            10
        );
    }

    private static final class FakeTelemetryHistoryPort implements TelemetryHistoryPort {

        private final List<TelemetryHistoryPoint> points;
        private HistoryRange lastRange;

        private FakeTelemetryHistoryPort() {
            this(List.of());
        }

        private FakeTelemetryHistoryPort(List<TelemetryHistoryPoint> points) {
            this.points = points;
        }

        @Override
        public void record(TelemetryDTO telemetry) {
            // no necesario en este test
        }

        @Override
        public List<TelemetryHistoryPoint> queryHistory(HistoryRange range) {
            this.lastRange = range;
            return points;
        }
    }

    private static final class FakeTelemetryStore implements TelemetryStore {
        private final Optional<TelemetryDTO> latest;
        private final boolean online;

        private FakeTelemetryStore(Optional<TelemetryDTO> latest, boolean online) {
            this.latest = latest;
            this.online = online;
        }

        @Override
        public Optional<TelemetryDTO> getLatest() {
            return latest;
        }

        @Override
        public Optional<TelemetrySnapshot> getLatestSnapshot() {
            return latest.map(t -> new TelemetrySnapshot(t, java.time.Instant.EPOCH));
        }

        @Override
        public void save(TelemetryDTO telemetry) {
            throw new UnsupportedOperationException("not needed in this test");
        }

        @Override
        public boolean isOnline() {
            return online;
        }
    }

    private static final class FakeCommandPublisher implements CommandPublisher {
        private CommandDTO lastPublished;

        @Override
        public void publish(CommandDTO command) {
            this.lastPublished = command;
        }
    }
}
