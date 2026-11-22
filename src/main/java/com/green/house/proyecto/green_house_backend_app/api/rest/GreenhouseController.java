package com.green.house.proyecto.green_house_backend_app.api.rest;

import com.green.house.proyecto.green_house_backend_app.domain.model.CommandDTO;
import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryDTO;
import com.green.house.proyecto.green_house_backend_app.domain.model.TelemetryHistoryPoint;
import com.green.house.proyecto.green_house_backend_app.domain.service.GreenhouseService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/greenhouse")
public class GreenhouseController {

    private final GreenhouseService greenhouseService;

    public GreenhouseController(GreenhouseService greenhouseService) {
        this.greenhouseService = greenhouseService;
    }

    @GetMapping("/telemetry")
    public ResponseEntity<TelemetryDTO> getTelemetry() {
        TelemetryDTO telemetry = greenhouseService.getTelemetry();
        return ResponseEntity.ok()
            .header("X-Device-Online", String.valueOf(greenhouseService.isDeviceOnline()))
            .body(telemetry);
    }

    @PostMapping("/commands")
    public CommandDTO applyCommand(@Valid @RequestBody CommandDTO command) {
        return greenhouseService.applyCommand(command);
    }

    @GetMapping("/telemetry/history")
    public List<TelemetryHistoryPoint> getHistory(
            @RequestParam(name = "range", defaultValue = "1h") String range) {
        return greenhouseService.getHistory(range);
    }
}
